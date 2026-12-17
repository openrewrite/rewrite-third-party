/*
 * Copyright 2026 the original author or authors.
 * <p>
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 * <p>
 * https://www.apache.org/licenses/LICENSE-2.0
 * <p>
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package org.openrewrite.aws.sdk;

import lombok.EqualsAndHashCode;
import lombok.Value;
import org.jspecify.annotations.Nullable;
import org.openrewrite.*;
import org.openrewrite.aws.sdk.search.FindAwsSdkV1MigrationTargets;
import org.openrewrite.java.ChangeType;
import org.openrewrite.java.JavaIsoVisitor;
import org.openrewrite.java.tree.J;
import org.openrewrite.java.tree.JavaType;
import org.openrewrite.java.tree.Space;
import org.openrewrite.java.tree.TypeTree;
import org.openrewrite.java.tree.TypeUtils;
import org.openrewrite.java.tree.JavaSourceFile;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

/**
 * The DynamoDB Lock Client lives in SDK v1's {@code com.amazonaws.services.dynamodbv2} packages, so v2-migration's naming
 * convention would rename its classes to SDK v2 classes that do not exist, such as {@code DynamoDbLockClient}, and strip the
 * {@code with} of its option builders. Its releases from 1.2.0 on keep those names and are built on SDK v2, so the
 * migration moves its types aside in the sources it migrates before the SDK v1 steps run, and back after them. The
 * recipes that look for SDK v1 clients by their names skip the lock client's in the other sources.
 */
@Value
@EqualsAndHashCode(callSuper = false)
public class ShieldDynamoDbLockClient extends Recipe {

    private static final String LOCK_CLIENT_PACKAGE = "com.amazonaws.services.dynamodbv2";
    static final String SHIELD_PACKAGE = "org.openrewrite.aws.sdk.shielded.dynamodblockclient";

    @Option(displayName = "Restore",
            description = "Move the shielded types back to the lock client's own names, rather than aside.",
            required = false)
    @Nullable
    Boolean restore;

    @Override
    public String getDisplayName() {
        return "Shield the DynamoDB Lock Client from AWS's SDK v1 to v2 migration";
    }

    @Override
    public String getDescription() {
        return "Renames the types of `com.amazonaws:dynamodb-lock-client`, which share SDK v1's DynamoDB packages, to " +
               "placeholders so that the SDK v1 migration steps leave them alone, or with `restore` back to their own names. " +
               "From 1.2.0 the lock client is built on SDK v2 under the same names.";
    }

    /**
     * Shields only the sources the SDK v1 steps migrate, so that a source left alone stays the same tree: in a later cycle
     * a migrated source that is left with the lock client alone would otherwise be moved back and forth again.
     */
    @Override
    public TreeVisitor<?, ExecutionContext> getVisitor() {
        boolean back = Boolean.TRUE.equals(restore);
        List<TreeVisitor<?, ExecutionContext>> renames = new ArrayList<>();
        for (String type : AwsSdkV2Coordinates.DYNAMODB_LOCK_CLIENT_TYPES) {
            String shielded = SHIELD_PACKAGE + type.substring(LOCK_CLIENT_PACKAGE.length());
            renames.add(back ? new ChangeType(shielded, type, true).getVisitor() : new ChangeType(type, shielded, true).getVisitor());
        }
        TreeVisitor<Tree, ExecutionContext> rename = new TreeVisitor<Tree, ExecutionContext>() {
            @Override
            public @Nullable Tree visit(@Nullable Tree tree, ExecutionContext ctx) {
                Tree t = tree;
                if (t instanceof JavaSourceFile) {
                    for (TreeVisitor<?, ExecutionContext> r : renames) {
                        t = r.visit(t, ctx);
                    }
                    if (back && t instanceof J.CompilationUnit) {
                        t = new ImportRestoredTypes(t != tree).visit(t, ctx);
                    }
                }
                return t;
            }
        };
        return back ? rename : Preconditions.check(new FindAwsSdkV1MigrationTargets().getVisitor(), rename);
    }

    /**
     * Steps in between may fold imports of the shielded types into one on demand, which the renames back leave in place,
     * or turn into one on demand of the lock client's package. Either is replaced with an import of each lock client type
     * the source uses, written out rather than added, as adding them would fold them into an import on demand of SDK v1's
     * package, which reads as SDK v1 to a later cycle.
     */
    @Value
    @EqualsAndHashCode(callSuper = false)
    private static class ImportRestoredTypes extends JavaIsoVisitor<ExecutionContext> {
        boolean renamed;

        @Override
        public J.CompilationUnit visitCompilationUnit(J.CompilationUnit cu, ExecutionContext ctx) {
            boolean lockClientOnDemand = renamed && onlyLockClientTypesOfItsPackage(cu);
            if (cu.getImports().stream().noneMatch(imp -> isShielded(imp) || lockClientOnDemand && isLockClientOnDemand(imp))) {
                return cu;
            }
            int at = -1;
            J.Import first = null;
            Set<String> types = new TreeSet<>();
            List<J.Import> others = new ArrayList<>();
            for (J.Import imp : cu.getImports()) {
                boolean lockClient = !imp.isStatic() && AwsSdkV2Coordinates.DYNAMODB_LOCK_CLIENT_TYPES.contains(imp.getTypeName());
                if (isShielded(imp) || lockClient || lockClientOnDemand && isLockClientOnDemand(imp)) {
                    if (first == null) {
                        at = others.size();
                        first = imp;
                    }
                    if (lockClient) {
                        types.add(imp.getTypeName());
                    }
                } else {
                    others.add(imp);
                }
            }
            if (first == null) {
                return cu;
            }
            for (JavaType type : cu.getTypesInUse().getTypesInUse()) {
                JavaType.FullyQualified fq = TypeUtils.asFullyQualified(type);
                if (fq != null) {
                    String fqn = fq.getFullyQualifiedName();
                    String outer = fqn.indexOf('$') < 0 ? fqn : fqn.substring(0, fqn.indexOf('$'));
                    if (AwsSdkV2Coordinates.DYNAMODB_LOCK_CLIENT_TYPES.contains(outer)) {
                        types.add(outer);
                    }
                }
            }
            List<J.Import> imports = new ArrayList<>(others.subList(0, at));
            for (String type : types) {
                J.FieldAccess qualid = TypeTree.build(type).withType(JavaType.ShallowClass.build(type));
                imports.add(first.withId(Tree.randomId())
                        .withPrefix(imports.size() == at ? first.getPrefix() : Space.format("\n"))
                        .withQualid(qualid.withPrefix(Space.SINGLE_SPACE)));
            }
            imports.addAll(others.subList(at, others.size()));
            return cu.withImports(imports);
        }

        private static boolean isShielded(J.Import imp) {
            return imp.getTypeName().startsWith(SHIELD_PACKAGE + ".");
        }

        private static boolean isLockClientOnDemand(J.Import imp) {
            return !imp.isStatic() && "*".equals(imp.getQualid().getSimpleName()) && LOCK_CLIENT_PACKAGE.equals(imp.getPackageName());
        }

        /**
         * Whether every type the source uses from the lock client's package is one of the lock client's, so that its import
         * on demand imports nothing of SDK v1.
         */
        private static boolean onlyLockClientTypesOfItsPackage(J.CompilationUnit cu) {
            for (JavaType type : cu.getTypesInUse().getTypesInUse()) {
                JavaType.FullyQualified fq = TypeUtils.asFullyQualified(type);
                if (fq != null && LOCK_CLIENT_PACKAGE.equals(fq.getPackageName()) &&
                    !AwsSdkV2Coordinates.DYNAMODB_LOCK_CLIENT_TYPES.contains(fq.getFullyQualifiedName().split("\\$")[0])) {
                    return false;
                }
            }
            return true;
        }
    }
}
