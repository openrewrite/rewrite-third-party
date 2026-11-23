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
import org.jspecify.annotations.Nullable;
import org.openrewrite.Cursor;
import org.openrewrite.ExecutionContext;
import org.openrewrite.Preconditions;
import org.openrewrite.Recipe;
import org.openrewrite.Tree;
import org.openrewrite.TreeVisitor;
import org.openrewrite.internal.ListUtils;
import org.openrewrite.java.JavaIsoVisitor;
import org.openrewrite.java.JavaTemplate;
import org.openrewrite.java.search.UsesType;
import org.openrewrite.java.tree.*;
import org.openrewrite.marker.Markers;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

public class MigrateEntryProcessors extends Recipe {

    private static final String ABSTRACT_ENTRY_PROCESSOR = "com.hazelcast.map.AbstractEntryProcessor";
    private static final String ENTRY_PROCESSOR = "com.hazelcast.map.EntryProcessor";
    private static final String ENTRY_BACKUP_PROCESSOR = "com.hazelcast.map.EntryBackupProcessor";

    @Getter
    final String displayName = "Migrate Hazelcast entry processors";

    @Getter
    final String description = "Hazelcast 4.0 removed `AbstractEntryProcessor` and `EntryBackupProcessor`, and gave `EntryProcessor` a " +
            "third type parameter for the result of `process`. An entry processor that extended " +
            "`AbstractEntryProcessor<K, V>` implements `EntryProcessor<K, V, Object>` instead, and one that it told " +
            "not to apply on backups, with `super(false)`, returns `null` from `getBackupProcessor()`. One that " +
            "implemented `EntryProcessor<K, V>` implements `EntryProcessor<K, V, Object>`, and its " +
            "`getBackupProcessor()` returns an `EntryProcessor<K, V, Object>`.";

    @Override
    public TreeVisitor<?, ExecutionContext> getVisitor() {
        return Preconditions.check(Preconditions.or(
                new UsesType<>(ABSTRACT_ENTRY_PROCESSOR, false),
                new UsesType<>(ENTRY_PROCESSOR, false)), new JavaIsoVisitor<ExecutionContext>() {

            @Override
            public J.ClassDeclaration visitClassDeclaration(J.ClassDeclaration classDecl, ExecutionContext ctx) {
                J.ClassDeclaration c = super.visitClassDeclaration(classDecl, ctx);
                TypeTree extended = c.getExtends();
                if (extended != null && TypeUtils.isOfClassType(extended.getType(), ABSTRACT_ENTRY_PROCESSOR)) {
                    Boolean applyOnBackup = applyOnBackup(c.getBody());
                    if (applyOnBackup == null) {
                        return c;
                    }
                    maybeRemoveImport(ABSTRACT_ENTRY_PROCESSOR);
                    maybeAddImport(ENTRY_PROCESSOR);
                    TypeTree implemented = entryProcessor(extended);
                    JLeftPadded<TypeTree> extendsClause = c.getPadding().getExtends();
                    JContainer<TypeTree> implementsClause = c.getPadding().getImplements();
                    if (implementsClause == null) {
                        implementsClause = JContainer.build(extendsClause.getBefore(),
                                Collections.singletonList(JRightPadded.build(implemented)), Markers.EMPTY);
                    } else {
                        List<JRightPadded<TypeTree>> elements = new ArrayList<>();
                        elements.add(JRightPadded.build(implemented));
                        for (JRightPadded<TypeTree> element : implementsClause.getPadding().getElements()) {
                            elements.add(element);
                        }
                        implementsClause = implementsClause.getPadding().withElements(elements);
                    }
                    c = c.getPadding().withExtends(null).getPadding().withImplements(implementsClause);
                    c = c.withBody(withoutSuperCalls(c.getBody()));
                    if (!applyOnBackup) {
                        c = addNoBackupProcessor(updateCursor(c), c.getBody(), implemented, ctx);
                    }
                    return c;
                }
                if (c.getImplements() != null) {
                    c = c.withImplements(ListUtils.map(c.getImplements(), this::withResultType));
                    c = c.withBody(withBackupProcessorType(c.getBody()));
                }
                return c;
            }

            @Override
            public J.NewClass visitNewClass(J.NewClass newClass, ExecutionContext ctx) {
                J.NewClass n = super.visitNewClass(newClass, ctx);
                if (n.getBody() == null || n.getClazz() == null) {
                    return n;
                }
                if (TypeUtils.isOfClassType(n.getClazz().getType(), ABSTRACT_ENTRY_PROCESSOR)) {
                    Boolean applyOnBackup = n.getArguments().isEmpty() || n.getArguments().get(0) instanceof J.Empty ?
                            Boolean.TRUE : literal(n.getArguments().get(0));
                    if (applyOnBackup == null) {
                        return n;
                    }
                    maybeRemoveImport(ABSTRACT_ENTRY_PROCESSOR);
                    maybeAddImport(ENTRY_PROCESSOR);
                    TypeTree implemented = entryProcessor((TypeTree) n.getClazz());
                    n = n.withClazz(implemented).withArguments(Collections.singletonList(
                            new J.Empty(Tree.randomId(), Space.EMPTY, Markers.EMPTY)));
                    if (!applyOnBackup) {
                        n = addNoBackupProcessor(updateCursor(n), n.getBody(), implemented, ctx);
                    }
                    return n;
                }
                if (n.getClazz() instanceof TypeTree && TypeUtils.isOfClassType(n.getClazz().getType(), ENTRY_PROCESSOR)) {
                    n = n.withBody(withBackupProcessorType(n.getBody()));
                }
                return n;
            }

            /**
             * Every {@code EntryProcessor<K, V>}, of a field, variable, parameter or anything else, as
             * {@code EntryProcessor<K, V, Object>}, since Hazelcast 3 processors returned an {@code Object}.
             */
            @Override
            public J.ParameterizedType visitParameterizedType(J.ParameterizedType type, ExecutionContext ctx) {
                J.ParameterizedType t = super.visitParameterizedType(type, ctx);
                JContainer<Expression> typeParameters = t.getPadding().getTypeParameters();
                if (typeParameters == null || typeParameters.getElements().size() != 2 ||
                    !TypeUtils.isOfClassType(t.getType(), ENTRY_PROCESSOR)) {
                    return t;
                }
                List<JRightPadded<Expression>> elements = new ArrayList<>(typeParameters.getPadding().getElements());
                List<JavaType> types = new ArrayList<>();
                for (JRightPadded<Expression> element : elements) {
                    types.add(element.getElement().getType());
                }
                JavaType.FullyQualified object = JavaType.ShallowClass.build("java.lang.Object");
                types.add(object);
                elements.add(JRightPadded.build((Expression) new J.Identifier(Tree.randomId(), Space.SINGLE_SPACE,
                        Markers.EMPTY, Collections.emptyList(), "Object", object, null)));
                return t.getPadding().withTypeParameters(typeParameters.getPadding().withElements(elements))
                        .withType(new JavaType.Parameterized(null, JavaType.ShallowClass.build(ENTRY_PROCESSOR), types));
            }

            private <T extends J> T addNoBackupProcessor(Cursor cursor, J.Block body, TypeTree entryProcessor, ExecutionContext ctx) {
                return JavaTemplate.builder("@Override\npublic " + entryProcessor.printTrimmed(cursor) +
                                            " getBackupProcessor() {\n    return null;\n}")
                        .imports(ENTRY_PROCESSOR)
                        .javaParser(Hazelcast5Parser.parser(ctx))
                        .build()
                        .apply(cursor, body.getCoordinates().lastStatement());
            }

            /**
             * {@code EntryProcessor<K, V>} as {@code EntryProcessor<K, V, Object>}.
             */
            private TypeTree withResultType(TypeTree typeTree) {
                if (typeTree instanceof J.ParameterizedType && TypeUtils.isOfClassType(typeTree.getType(), ENTRY_PROCESSOR)) {
                    J.ParameterizedType parameterized = (J.ParameterizedType) typeTree;
                    if (parameterized.getTypeParameters() != null && parameterized.getTypeParameters().size() == 2) {
                        return entryProcessor(typeTree);
                    }
                }
                return typeTree;
            }

            /**
             * A {@code getBackupProcessor()} that returns an {@code EntryBackupProcessor<K, V>} returns an
             * {@code EntryProcessor<K, V, Object>} instead.
             */
            private J.Block withBackupProcessorType(J.Block body) {
                return body.withStatements(ListUtils.map(body.getStatements(), statement -> {
                    if (statement instanceof J.MethodDeclaration) {
                        J.MethodDeclaration method = (J.MethodDeclaration) statement;
                        TypeTree returnType = method.getReturnTypeExpression();
                        if ("getBackupProcessor".equals(method.getSimpleName()) && method.getParameters().stream().allMatch(J.Empty.class::isInstance) &&
                            returnType != null && TypeUtils.isOfClassType(returnType.getType(), ENTRY_BACKUP_PROCESSOR)) {
                            maybeRemoveImport(ENTRY_BACKUP_PROCESSOR);
                            return method.withReturnTypeExpression(entryProcessor(returnType));
                        }
                    }
                    return statement;
                }));
            }
        });
    }

    /**
     * Whether the constructors of a subclass of {@code AbstractEntryProcessor} have it apply on backups, or
     * {@code null} when they decide it at runtime, or disagree.
     */
    private static @Nullable Boolean applyOnBackup(J.Block body) {
        Boolean applyOnBackup = null;
        boolean anyConstructor = false;
        for (Statement statement : body.getStatements()) {
            if (statement instanceof J.MethodDeclaration && ((J.MethodDeclaration) statement).isConstructor()) {
                anyConstructor = true;
                J.MethodDeclaration constructor = (J.MethodDeclaration) statement;
                Boolean this_ = Boolean.TRUE;
                J.MethodInvocation superCall = superCall(constructor);
                if (superCall != null && !superCall.getArguments().isEmpty() && !(superCall.getArguments().get(0) instanceof J.Empty)) {
                    this_ = literal(superCall.getArguments().get(0));
                    if (this_ == null) {
                        return null;
                    }
                } else if (constructor.getBody() != null && !constructor.getBody().getStatements().isEmpty() &&
                           isThisCall(constructor.getBody().getStatements().get(0))) {
                    continue;
                }
                if (applyOnBackup != null && !applyOnBackup.equals(this_)) {
                    return null;
                }
                applyOnBackup = this_;
            }
        }
        return anyConstructor && applyOnBackup != null ? applyOnBackup : Boolean.TRUE;
    }

    private static J.Block withoutSuperCalls(J.Block body) {
        return body.withStatements(ListUtils.map(body.getStatements(), statement -> {
            if (statement instanceof J.MethodDeclaration && ((J.MethodDeclaration) statement).isConstructor()) {
                J.MethodDeclaration constructor = (J.MethodDeclaration) statement;
                J.MethodInvocation superCall = superCall(constructor);
                if (superCall != null && constructor.getBody() != null) {
                    return constructor.withBody(constructor.getBody().withStatements(
                            ListUtils.map(constructor.getBody().getStatements(), s -> s == superCall ? null : s)));
                }
            }
            return statement;
        }));
    }

    private static J.@Nullable MethodInvocation superCall(J.MethodDeclaration constructor) {
        if (constructor.getBody() == null || constructor.getBody().getStatements().isEmpty()) {
            return null;
        }
        Statement first = constructor.getBody().getStatements().get(0);
        if (first instanceof J.MethodInvocation && "super".equals(((J.MethodInvocation) first).getSimpleName())) {
            return (J.MethodInvocation) first;
        }
        return null;
    }

    private static boolean isThisCall(Statement statement) {
        return statement instanceof J.MethodInvocation && "this".equals(((J.MethodInvocation) statement).getSimpleName());
    }

    private static @Nullable Boolean literal(Expression expression) {
        if (expression instanceof J.Literal && ((J.Literal) expression).getValue() instanceof Boolean) {
            return (Boolean) ((J.Literal) expression).getValue();
        }
        return null;
    }

    /**
     * {@code EntryProcessor<K, V, Object>} for the {@code K} and {@code V} of the given type, or a raw
     * {@code EntryProcessor} for a raw one.
     */
    private static TypeTree entryProcessor(TypeTree original) {
        JavaType.ShallowClass entryProcessor = JavaType.ShallowClass.build(ENTRY_PROCESSOR);
        if (original instanceof J.ParameterizedType) {
            J.ParameterizedType parameterized = (J.ParameterizedType) original;
            J.Identifier clazz = new J.Identifier(Tree.randomId(), parameterized.getClazz().getPrefix(), Markers.EMPTY,
                    Collections.emptyList(), "EntryProcessor", entryProcessor, null);
            JContainer<Expression> typeParameters = parameterized.getPadding().getTypeParameters();
            if (typeParameters == null) {
                return parameterized.withClazz(clazz).withType(entryProcessor);
            }
            List<JRightPadded<Expression>> elements = new ArrayList<>(typeParameters.getPadding().getElements());
            List<JavaType> types = new ArrayList<>();
            for (JRightPadded<Expression> element : elements) {
                types.add(element.getElement().getType());
            }
            JavaType.FullyQualified object = JavaType.ShallowClass.build("java.lang.Object");
            types.add(object);
            elements.add(JRightPadded.build((Expression) new J.Identifier(Tree.randomId(), Space.SINGLE_SPACE, Markers.EMPTY,
                    Collections.emptyList(), "Object", object, null)));
            return parameterized.withClazz(clazz)
                    .getPadding().withTypeParameters(typeParameters.getPadding().withElements(elements))
                    .withType(new JavaType.Parameterized(null, entryProcessor, types));
        }
        return new J.Identifier(Tree.randomId(), original.getPrefix(), Markers.EMPTY, Collections.emptyList(),
                "EntryProcessor", entryProcessor, null);
    }
}
