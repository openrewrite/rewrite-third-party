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
import org.openrewrite.internal.ListUtils;
import org.openrewrite.java.ChangeType;
import org.openrewrite.java.JavaIsoVisitor;
import org.openrewrite.java.tree.J;
import org.openrewrite.java.tree.JavaSourceFile;

import java.util.ArrayList;
import java.util.List;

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
                        t = new ImportRestoredTypes().visit(t, ctx);
                    }
                }
                return t;
            }
        };
        return back ? rename : Preconditions.check(new FindAwsSdkV1MigrationTargets().getVisitor(), rename);
    }

    /**
     * Steps in between may fold imports of the shielded types into one on demand, which the renames back leave in place.
     */
    private static class ImportRestoredTypes extends JavaIsoVisitor<ExecutionContext> {
        @Override
        public J.CompilationUnit visitCompilationUnit(J.CompilationUnit cu, ExecutionContext ctx) {
            if (cu.getImports().stream().noneMatch(ImportRestoredTypes::isShielded)) {
                return cu;
            }
            J.CompilationUnit c = cu.withImports(ListUtils.map(cu.getImports(), imp -> isShielded(imp) ? null : imp));
            if (!c.getImports().isEmpty() && c.getImports().get(0) != cu.getImports().get(0)) {
                c = c.withImports(ListUtils.mapFirst(c.getImports(), imp -> imp.withPrefix(cu.getImports().get(0).getPrefix())));
            }
            for (String type : AwsSdkV2Coordinates.DYNAMODB_LOCK_CLIENT_TYPES) {
                maybeAddImport(type);
            }
            return c;
        }

        private static boolean isShielded(J.Import imp) {
            return imp.getTypeName().startsWith(SHIELD_PACKAGE + ".");
        }
    }
}
