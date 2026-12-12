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

import lombok.Getter;
import org.jspecify.annotations.Nullable;
import org.openrewrite.ExecutionContext;
import org.openrewrite.Recipe;
import org.openrewrite.TreeVisitor;
import org.openrewrite.internal.ListUtils;
import org.openrewrite.java.JavaIsoVisitor;
import org.openrewrite.java.JavaVisitor;
import org.openrewrite.java.search.UsesType;
import org.openrewrite.java.tree.*;

import java.util.*;

/**
 * v2-migration renames each SDK v1 type to its SDK v2 counterpart by simple name and imports it, also where the file
 * already declares, imports or uses a type of that name from its own package, such as a project class {@code S3Client}.
 * The file then no longer compiles, or its own type's references silently resolve to the SDK v2 one.
 */
public class QualifyCollidingAwsSdkV2Types extends Recipe {

    private static final String V2_PREFIX = "software.amazon.awssdk.";

    @Getter
    final String displayName = "Fully qualify AWS SDK v2 types whose simple name a file already uses";

    @Getter
    final String description = "Writes the AWS SDK v2 types that the migration put in place of SDK v1 types by their fully " +
            "qualified names, and drops their imports, in files that declare, import or refer to another type of the same " +
            "simple name, such as a project's own `S3Client`. The project's type keeps its simple name.";

    @Override
    public TreeVisitor<?, ExecutionContext> getVisitor() {
        return JavaOnly.check(new UsesType<>("software.amazon.awssdk..*", false), new JavaIsoVisitor<ExecutionContext>() {
            @Override
            public J.CompilationUnit visitCompilationUnit(J.CompilationUnit cu, ExecutionContext ctx) {
                Map<String, Set<String>> others = otherTypesBySimpleName(cu);
                Set<String> colliding = new HashSet<>();
                new JavaIsoVisitor<Set<String>>() {
                    @Override
                    public J.Import visitImport(J.Import anImport, Set<String> c) {
                        return anImport;
                    }

                    @Override
                    public J.Identifier visitIdentifier(J.Identifier identifier, Set<String> c) {
                        String v2 = v2TypeNamedBy(identifier, getCursor());
                        if (v2 != null && others.getOrDefault(identifier.getSimpleName(), Collections.emptySet()).stream()
                                .anyMatch(o -> !o.equals(v2))) {
                            c.add(v2);
                        }
                        return identifier;
                    }
                }.visit(cu, colliding);
                if (colliding.isEmpty()) {
                    return cu;
                }

                J.CompilationUnit c = (J.CompilationUnit) new JavaVisitor<ExecutionContext>() {
                    @Override
                    public J visitImport(J.Import anImport, ExecutionContext ctx) {
                        return anImport;
                    }

                    @Override
                    public J visitIdentifier(J.Identifier identifier, ExecutionContext ctx) {
                        String v2 = v2TypeNamedBy(identifier, getCursor());
                        if (v2 == null || !colliding.contains(v2)) {
                            return identifier;
                        }
                        Expression qualified = TypeTree.build(v2.replace('$', '.'));
                        return qualified.withType(identifier.getType())
                                .withPrefix(identifier.getPrefix())
                                .withMarkers(identifier.getMarkers());
                    }
                }.visitNonNull(cu, ctx);

                J.CompilationUnit withoutImports = c.withImports(ListUtils.map(c.getImports(), imp ->
                        !imp.isStatic() && colliding.contains(imp.getTypeName()) ? null : imp));
                if (!withoutImports.getImports().isEmpty() && !c.getImports().isEmpty() &&
                    withoutImports.getImports().get(0) != c.getImports().get(0)) {
                    // Keep the first import's position when it was the one removed
                    withoutImports = withoutImports.withImports(ListUtils.mapFirst(withoutImports.getImports(),
                            imp -> imp.withPrefix(c.getImports().get(0).getPrefix())));
                }
                return withoutImports;
            }
        });
    }

    /**
     * The types other than SDK v2's that the file declares, imports or refers to by simple name.
     */
    private static Map<String, Set<String>> otherTypesBySimpleName(J.CompilationUnit cu) {
        Map<String, Set<String>> others = new HashMap<>();
        for (J.Import imp : cu.getImports()) {
            String type = imp.getTypeName();
            if (!imp.isStatic() && !"*".equals(imp.getQualid().getSimpleName()) && !type.startsWith(V2_PREFIX)) {
                String name = imp.getAlias() != null ? imp.getAlias().getSimpleName() : imp.getQualid().getSimpleName();
                others.computeIfAbsent(name, k -> new HashSet<>()).add(type);
            }
        }
        new JavaIsoVisitor<Map<String, Set<String>>>() {
            @Override
            public J.Import visitImport(J.Import anImport, Map<String, Set<String>> o) {
                return anImport;
            }

            @Override
            public J.ClassDeclaration visitClassDeclaration(J.ClassDeclaration classDecl, Map<String, Set<String>> o) {
                if (classDecl.getType() != null) {
                    o.computeIfAbsent(classDecl.getSimpleName(), k -> new HashSet<>()).add(classDecl.getType().getFullyQualifiedName());
                }
                return super.visitClassDeclaration(classDecl, o);
            }

            @Override
            public J.Identifier visitIdentifier(J.Identifier identifier, Map<String, Set<String>> o) {
                JavaType.FullyQualified type = namedType(identifier, getCursor());
                if (type != null && !type.getFullyQualifiedName().startsWith(V2_PREFIX)) {
                    o.computeIfAbsent(identifier.getSimpleName(), k -> new HashSet<>()).add(type.getFullyQualifiedName());
                }
                return identifier;
            }
        }.visit(cu, others);
        return others;
    }

    private static @Nullable String v2TypeNamedBy(J.Identifier identifier, org.openrewrite.Cursor cursor) {
        JavaType.FullyQualified type = namedType(identifier, cursor);
        return type != null && type.getFullyQualifiedName().startsWith(V2_PREFIX) ? type.getFullyQualifiedName() : null;
    }

    /**
     * The type an identifier names by its simple name, as opposed to a variable, a method or a qualified name's last part.
     */
    private static JavaType.@Nullable FullyQualified namedType(J.Identifier identifier, org.openrewrite.Cursor cursor) {
        if (identifier.getFieldType() != null || !(identifier.getType() instanceof JavaType.Class) ||
            identifier.getType() instanceof JavaType.Parameterized) {
            return null;
        }
        Object parent = cursor.getParentTreeCursor().getValue();
        if (parent instanceof J.FieldAccess && ((J.FieldAccess) parent).getName() == identifier ||
            parent instanceof J.MethodInvocation && ((J.MethodInvocation) parent).getName() == identifier ||
            parent instanceof J.MethodDeclaration && ((J.MethodDeclaration) parent).getName() == identifier ||
            parent instanceof J.ClassDeclaration && ((J.ClassDeclaration) parent).getName() == identifier) {
            return null;
        }
        JavaType.FullyQualified type = (JavaType.FullyQualified) identifier.getType();
        String className = type.getClassName();
        String simpleName = className.substring(className.lastIndexOf('.') + 1);
        return simpleName.equals(identifier.getSimpleName()) ? type : null;
    }
}
