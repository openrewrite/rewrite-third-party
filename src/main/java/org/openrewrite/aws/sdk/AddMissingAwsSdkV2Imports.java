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
import org.openrewrite.Cursor;
import org.openrewrite.ExecutionContext;
import org.openrewrite.Recipe;
import org.openrewrite.Tree;
import org.openrewrite.TreeVisitor;
import org.openrewrite.java.JavaIsoVisitor;
import org.openrewrite.java.JavaVisitor;
import org.openrewrite.java.search.UsesType;
import org.openrewrite.java.tree.*;
import org.openrewrite.marker.Markers;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import static java.util.Collections.emptyList;

public class AddMissingAwsSdkV2Imports extends Recipe {

    private static final String V2_PREFIX = "software.amazon.awssdk.";

    @Getter
    final String displayName = "Import the AWS SDK v2 types the migration names without importing them";

    @Getter
    final String description = "Runs after `software.amazon.awssdk.v2migration.AwsSdkJavaV1ToV2`, whose S3 templates write " +
            "types such as `ResponseInputStream<GetObjectResponse>` in place of a v1 `S3Object` without importing them. Adds an " +
            "import for each SDK v2 type the file names by its simple name that no import, on demand or not, and no type " +
            "of the file's own package provides. A type it writes as one identifier with its type arguments, " +
            "`ResponseInputStream<GetObjectResponse>`, becomes a parameterized type, so that its imports are seen as used.";

    @Override
    public TreeVisitor<?, ExecutionContext> getVisitor() {
        return JavaOnly.check(new UsesType<>("software.amazon.awssdk..*", false), new JavaVisitor<ExecutionContext>() {
            @Override
            public J visitIdentifier(J.Identifier identifier, ExecutionContext ctx) {
                J.ParameterizedType parameterized = asParameterizedType(identifier);
                return parameterized == null ? identifier : parameterized;
            }

            @Override
            public J visitCompilationUnit(J.CompilationUnit compilationUnit, ExecutionContext ctx) {
                J.CompilationUnit cu = (J.CompilationUnit) super.visitCompilationUnit(compilationUnit, ctx);
                Set<String> named = new LinkedHashSet<>();
                new JavaIsoVisitor<Set<String>>() {
                    @Override
                    public J.Import visitImport(J.Import anImport, Set<String> n) {
                        return anImport;
                    }

                    @Override
                    public J.Package visitPackage(J.Package pkg, Set<String> n) {
                        return pkg;
                    }

                    @Override
                    public J.Identifier visitIdentifier(J.Identifier identifier, Set<String> n) {
                        JavaType.FullyQualified type = namedTopLevelV2Type(identifier, getCursor());
                        if (type != null) {
                            n.add(type.getFullyQualifiedName());
                        }
                        return identifier;
                    }
                }.visit(cu, named);
                for (String fqn : named) {
                    if (!isVisible(cu, fqn)) {
                        maybeAddImport(fqn);
                    }
                }
                return cu;
            }
        });
    }

    /**
     * v2-migration writes {@code ResponseInputStream<GetObjectResponse>} as one identifier, whose names neither imports nor
     * a search for the types they name can see.
     */
    private static J.@Nullable ParameterizedType asParameterizedType(J.Identifier identifier) {
        String name = identifier.getSimpleName();
        if (!(identifier.getType() instanceof JavaType.Parameterized) || !name.matches("[\\w$]+<[\\w$]+(\\s*,\\s*[\\w$]+)*>")) {
            return null;
        }
        JavaType.Parameterized type = (JavaType.Parameterized) identifier.getType();
        String[] arguments = name.substring(name.indexOf('<') + 1, name.length() - 1).split("\\s*,\\s*");
        if (arguments.length != type.getTypeParameters().size()) {
            return null;
        }
        List<JRightPadded<Expression>> parameters = new ArrayList<>(arguments.length);
        for (int i = 0; i < arguments.length; i++) {
            JavaType argument = type.getTypeParameters().get(i);
            if (!(argument instanceof JavaType.FullyQualified) || argument instanceof JavaType.Parameterized ||
                !((JavaType.FullyQualified) argument).getClassName().equals(arguments[i])) {
                return null;
            }
            parameters.add(JRightPadded.build(new J.Identifier(Tree.randomId(), i == 0 ? Space.EMPTY : Space.SINGLE_SPACE,
                    Markers.EMPTY, emptyList(), arguments[i], argument, null)));
        }
        return new J.ParameterizedType(Tree.randomId(), identifier.getPrefix(), identifier.getMarkers(),
                identifier.withId(Tree.randomId()).withPrefix(Space.EMPTY).withMarkers(Markers.EMPTY)
                        .withSimpleName(name.substring(0, name.indexOf('<'))).withType(type.getType()),
                JContainer.build(Space.EMPTY, parameters, Markers.EMPTY), type);
    }

    private static boolean isTopLevelV2(JavaType.FullyQualified type) {
        return type.getFullyQualifiedName().startsWith(V2_PREFIX) && type.getOwningClass() == null;
    }

    private static boolean isVisible(J.CompilationUnit cu, String fqn) {
        String pkg = fqn.substring(0, fqn.lastIndexOf('.'));
        String simpleName = fqn.substring(fqn.lastIndexOf('.') + 1);
        if (cu.getPackageDeclaration() != null &&
            pkg.equals(cu.getPackageDeclaration().getExpression().printTrimmed(new Cursor(null, cu)))) {
            return true;
        }
        for (J.Import imp : cu.getImports()) {
            if (imp.isStatic()) {
                continue;
            }
            String name = imp.getQualid().getSimpleName();
            if ("*".equals(name) ? imp.getPackageName().equals(pkg) : name.equals(simpleName)) {
                // An import of another type of that name is left for the collision to be resolved by qualifying
                return true;
            }
        }
        return false;
    }

    /**
     * A top-level SDK v2 class that an identifier names by its simple name, as opposed to a variable, a method or a part
     * of a qualified name.
     */
    private static JavaType.@Nullable FullyQualified namedTopLevelV2Type(J.Identifier identifier, Cursor cursor) {
        if (identifier.getFieldType() != null || !(identifier.getType() instanceof JavaType.Class) ||
            identifier.getType() instanceof JavaType.Parameterized) {
            return null;
        }
        JavaType.FullyQualified type = (JavaType.FullyQualified) identifier.getType();
        if (!isTopLevelV2(type) || !type.getClassName().equals(identifier.getSimpleName())) {
            return null;
        }
        Object parent = cursor.getParentTreeCursor().getValue();
        if (parent instanceof J.FieldAccess && ((J.FieldAccess) parent).getName() == identifier ||
            parent instanceof J.MethodInvocation && ((J.MethodInvocation) parent).getName() == identifier ||
            parent instanceof J.MethodDeclaration && ((J.MethodDeclaration) parent).getName() == identifier ||
            parent instanceof J.ClassDeclaration && ((J.ClassDeclaration) parent).getName() == identifier) {
            return null;
        }
        return type;
    }
}
