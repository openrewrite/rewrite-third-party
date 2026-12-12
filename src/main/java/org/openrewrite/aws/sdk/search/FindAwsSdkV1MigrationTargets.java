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
package org.openrewrite.aws.sdk.search;

import lombok.Getter;
import org.jspecify.annotations.Nullable;
import org.openrewrite.*;
import org.openrewrite.aws.sdk.AwsSdkV2Coordinates;
import org.openrewrite.java.JavaIsoVisitor;
import org.openrewrite.java.tree.J;
import org.openrewrite.java.tree.JavaType;
import org.openrewrite.java.tree.TypeUtils;
import org.openrewrite.marker.SearchResult;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

public class FindAwsSdkV1MigrationTargets extends ScanningRecipe<Set<String>> {

    @Getter
    final String displayName = "Find inputs to AWS's SDK v1 to v2 migration";

    @Getter
    final String description = "Marks Java sources that use `com.amazonaws` types other than the DynamoDB Lock Client's, and the Maven and Gradle build files that declare " +
            "`com.amazonaws` artifacts the migration renames. Types the repository declares itself in `com.amazonaws` packages, as " +
            "the DynamoDB Streams Kinesis Adapter does, do not count, since AWS's recipes would rename them as if they were SDK " +
            "types. Used as a precondition because AWS's recipes fail or half-migrate on other languages and " +
            "can throw on sources already on SDK v2.";

    @Override
    public Set<String> getInitialValue(ExecutionContext ctx) {
        return ConcurrentHashMap.newKeySet();
    }

    @Override
    public TreeVisitor<?, ExecutionContext> getScanner(Set<String> declared) {
        return new TreeVisitor<Tree, ExecutionContext>() {
            @Override
            public @Nullable Tree visit(@Nullable Tree tree, ExecutionContext ctx) {
                if (tree instanceof J.CompilationUnit) {
                    declared.addAll(declaredAmazonawsTypes((J.CompilationUnit) tree));
                }
                return tree;
            }
        };
    }

    @Override
    public TreeVisitor<?, ExecutionContext> getVisitor(Set<String> declared) {
        return new TreeVisitor<Tree, ExecutionContext>() {
            @Override
            public @Nullable Tree visit(@Nullable Tree tree, ExecutionContext ctx) {
                if (!(tree instanceof SourceFile)) {
                    return tree;
                }
                SourceFile sf = (SourceFile) tree;
                String path = sf.getSourcePath().toString().replace('\\', '/');
                if (tree instanceof J.CompilationUnit && path.endsWith(".java")) {
                    J.CompilationUnit cu = (J.CompilationUnit) tree;
                    return usesForeignAmazonawsType(cu, declared) && usesMoreThanDynamoDbLockClient(cu, declared) ?
                            SearchResult.found(tree) : tree;
                }
                // AWS's type changes otherwise make invisible edits to build files without SDK v1, which never stabilize
                return isBuildFile(path) && sf.printAll().contains("com.amazonaws") ? SearchResult.found(tree) : tree;
            }
        };
    }

    /**
     * The classes, interfaces, enums and records a source declares in {@code com.amazonaws} packages.
     */
    public static Set<String> declaredAmazonawsTypes(J.CompilationUnit cu) {
        Set<String> declared = ConcurrentHashMap.newKeySet();
        new JavaIsoVisitor<Set<String>>() {
            @Override
            public J.ClassDeclaration visitClassDeclaration(J.ClassDeclaration classDecl, Set<String> d) {
                if (classDecl.getType() != null && classDecl.getType().getFullyQualifiedName().startsWith("com.amazonaws.")) {
                    d.add(classDecl.getType().getFullyQualifiedName());
                }
                return super.visitClassDeclaration(classDecl, d);
            }
        }.visit(cu, declared);
        return declared;
    }

    private static boolean usesForeignAmazonawsType(J.CompilationUnit cu, Set<String> declared) {
        for (JavaType type : cu.getTypesInUse().getTypesInUse()) {
            if (type instanceof JavaType.FullyQualified && isForeign(((JavaType.FullyQualified) type).getFullyQualifiedName(), declared)) {
                return true;
            }
        }
        for (JavaType.Method m : cu.getTypesInUse().getUsedMethods()) {
            if (isForeign(m.getDeclaringType().getFullyQualifiedName(), declared)) {
                return true;
            }
        }
        for (J.Import imp : cu.getImports()) {
            // An import of a type the parser could not resolve still names it
            if (!imp.getPackageName().startsWith("com.amazonaws.")) {
                continue;
            }
            if ("*".equals(imp.getQualid().getSimpleName()) && !imp.isStatic()) {
                String pkg = imp.getPackageName() + ".";
                if (declared.stream().noneMatch(d -> d.startsWith(pkg) && d.indexOf('.', pkg.length()) < 0)) {
                    return true;
                }
            } else if (isForeign(imp.getTypeName(), declared)) {
                return true;
            }
        }
        return false;
    }

    private static boolean isForeign(String fqn, Set<String> declared) {
        return fqn.startsWith("com.amazonaws.") && !declared.contains(fqn);
    }

    /**
     * The DynamoDB Lock Client shares SDK v1's packages, but from 1.2.0 on is built on SDK v2 under the same names, so a
     * source that only uses it has nothing to migrate.
     */
    private static boolean usesMoreThanDynamoDbLockClient(J.CompilationUnit cu, Set<String> declared) {
        // What the code refers to, rather than the types in use, which also hold the parameter types of the lock client's
        // methods: SDK v1 types before 1.2.0
        AtomicBoolean found = new AtomicBoolean();
        new JavaIsoVisitor<AtomicBoolean>() {
            @Override
            public @Nullable J visit(@Nullable Tree tree, AtomicBoolean f) {
                return f.get() ? (J) tree : super.visit(tree, f);
            }

            @Override
            public J.Import visitImport(J.Import anImport, AtomicBoolean f) {
                if (isV1OutsideLockClient(anImport.getTypeName(), declared)) {
                    f.set(true);
                }
                return anImport;
            }

            @Override
            public J.Identifier visitIdentifier(J.Identifier identifier, AtomicBoolean f) {
                check(identifier.getType(), f);
                return identifier;
            }

            @Override
            public J.MethodInvocation visitMethodInvocation(J.MethodInvocation method, AtomicBoolean f) {
                if (method.getMethodType() != null) {
                    check(method.getMethodType().getDeclaringType(), f);
                }
                return super.visitMethodInvocation(method, f);
            }

            @Override
            public J.MemberReference visitMemberReference(J.MemberReference memberRef, AtomicBoolean f) {
                if (memberRef.getMethodType() != null) {
                    check(memberRef.getMethodType().getDeclaringType(), f);
                }
                return super.visitMemberReference(memberRef, f);
            }

            private void check(@Nullable JavaType type, AtomicBoolean f) {
                JavaType.FullyQualified fq = TypeUtils.asFullyQualified(type);
                if (fq != null && isV1OutsideLockClient(fq.getFullyQualifiedName(), declared)) {
                    f.set(true);
                }
            }
        }.visit(cu, found);
        return found.get();
    }

    private static boolean isV1OutsideLockClient(String fqn, Set<String> declared) {
        return isForeign(fqn, declared) && !AwsSdkV2Coordinates.isDynamoDbLockClientType(fqn);
    }

    static boolean isBuildFile(String path) {
        String name = path.substring(path.lastIndexOf('/') + 1);
        return "pom.xml".equals(name) || name.endsWith(".gradle") || name.endsWith(".gradle.kts") ||
               name.endsWith(".versions.toml");
    }
}
