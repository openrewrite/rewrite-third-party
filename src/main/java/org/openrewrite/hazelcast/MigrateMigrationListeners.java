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
package org.openrewrite.hazelcast;

import lombok.Getter;
import org.openrewrite.Cursor;
import org.openrewrite.ExecutionContext;
import org.openrewrite.Preconditions;
import org.openrewrite.Recipe;
import org.openrewrite.TreeVisitor;
import org.openrewrite.internal.ListUtils;
import org.openrewrite.java.JavaIsoVisitor;
import org.openrewrite.java.JavaTemplate;
import org.openrewrite.java.search.UsesType;
import org.openrewrite.java.tree.*;

public class MigrateMigrationListeners extends Recipe {

    private static final String MIGRATION_LISTENER = "com.hazelcast.core.MigrationListener";
    private static final String MIGRATION_EVENT = "com.hazelcast.core.MigrationEvent";
    private static final String MIGRATION_STATE = "com.hazelcast.partition.MigrationState";

    @Getter
    final String displayName = "Migrate implementations of `MigrationListener`";

    @Getter
    final String description = "Hazelcast 4.0 reports a partition migration as a whole, with `migrationStarted(MigrationState)` and " +
            "`migrationFinished(MigrationState)`, and each replica that migrates with " +
            "`replicaMigrationCompleted(ReplicaMigrationEvent)` and `replicaMigrationFailed(ReplicaMigrationEvent)`. " +
            "This renames `migrationCompleted` and `migrationFailed` accordingly, has `migrationStarted` take a " +
            "`MigrationState`, and adds an empty `migrationFinished` where there is none. A `migrationStarted` " +
            "that reads its event still needs to be rewritten by hand, since no event is given per partition anymore.";

    @Override
    public TreeVisitor<?, ExecutionContext> getVisitor() {
        return Preconditions.check(new UsesType<>(MIGRATION_LISTENER, false), new JavaIsoVisitor<ExecutionContext>() {
            @Override
            public J.ClassDeclaration visitClassDeclaration(J.ClassDeclaration classDecl, ExecutionContext ctx) {
                J.ClassDeclaration c = super.visitClassDeclaration(classDecl, ctx);
                if (!isMigrationListener(c.getType()) || c.getKind() != J.ClassDeclaration.Kind.Type.Class) {
                    return c;
                }
                J.Block body = migrate(c.getBody());
                c = c.withBody(body);
                if (!declaresMigrationFinished(body)) {
                    c = addMigrationFinished(updateCursor(c), c.getBody(), ctx);
                }
                return c;
            }

            @Override
            public J.NewClass visitNewClass(J.NewClass newClass, ExecutionContext ctx) {
                J.NewClass n = super.visitNewClass(newClass, ctx);
                if (n.getBody() == null || !isMigrationListener(n.getType())) {
                    return n;
                }
                J.Block body = migrate(n.getBody());
                n = n.withBody(body);
                if (!declaresMigrationFinished(body)) {
                    n = addMigrationFinished(updateCursor(n), n.getBody(), ctx);
                }
                return n;
            }

            private <T extends J> T addMigrationFinished(Cursor cursor, J.Block body, ExecutionContext ctx) {
                maybeAddImport(MIGRATION_STATE);
                return JavaTemplate.builder("@Override\npublic void migrationFinished(MigrationState state) {\n}")
                        .imports(MIGRATION_STATE)
                        .javaParser(Hazelcast5Parser.parser(ctx))
                        .build()
                        .apply(cursor, body.getCoordinates().lastStatement());
            }

            private J.Block migrate(J.Block body) {
                return body.withStatements(ListUtils.map(body.getStatements(), statement -> {
                    if (!(statement instanceof J.MethodDeclaration)) {
                        return statement;
                    }
                    J.MethodDeclaration method = (J.MethodDeclaration) statement;
                    if (!takesMigrationEvent(method)) {
                        return method;
                    }
                    switch (method.getSimpleName()) {
                        case "migrationCompleted":
                            return rename(method, "replicaMigrationCompleted");
                        case "migrationFailed":
                            return rename(method, "replicaMigrationFailed");
                        case "migrationStarted":
                            maybeAddImport(MIGRATION_STATE);
                            return method.withParameters(ListUtils.map(method.getParameters(), parameter -> {
                                J.VariableDeclarations declarations = (J.VariableDeclarations) parameter;
                                JavaType.FullyQualified state = JavaType.ShallowClass.build(MIGRATION_STATE);
                                TypeTree typeExpression = declarations.getTypeExpression();
                                return typeExpression == null ? declarations : declarations.withTypeExpression(
                                        new J.Identifier(org.openrewrite.Tree.randomId(), typeExpression.getPrefix(),
                                                org.openrewrite.marker.Markers.EMPTY, java.util.Collections.emptyList(),
                                                "MigrationState", state, null));
                            }));
                        default:
                            return method;
                    }
                }));
            }
        });
    }

    private static J.MethodDeclaration rename(J.MethodDeclaration method, String name) {
        return method.withName(method.getName().withSimpleName(name))
                .withMethodType(method.getMethodType() == null ? null : method.getMethodType().withName(name));
    }

    private static boolean takesMigrationEvent(J.MethodDeclaration method) {
        return method.getParameters().size() == 1 &&
               method.getParameters().get(0) instanceof J.VariableDeclarations &&
               TypeUtils.isOfClassType(((J.VariableDeclarations) method.getParameters().get(0)).getType(), MIGRATION_EVENT);
    }

    private static boolean declaresMigrationFinished(J.Block body) {
        for (Statement statement : body.getStatements()) {
            if (statement instanceof J.MethodDeclaration && "migrationFinished".equals(((J.MethodDeclaration) statement).getSimpleName())) {
                return true;
            }
        }
        return false;
    }

    private static boolean isMigrationListener(JavaType type) {
        return TypeUtils.isAssignableTo(MIGRATION_LISTENER, type);
    }
}
