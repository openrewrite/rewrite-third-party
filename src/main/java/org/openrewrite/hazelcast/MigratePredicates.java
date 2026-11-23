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
import org.openrewrite.ExecutionContext;
import org.openrewrite.Preconditions;
import org.openrewrite.Recipe;
import org.openrewrite.TreeVisitor;
import org.openrewrite.java.JavaTemplate;
import org.openrewrite.java.JavaVisitor;
import org.openrewrite.java.MethodMatcher;
import org.openrewrite.java.search.UsesType;
import org.openrewrite.java.tree.Expression;
import org.openrewrite.java.tree.J;
import org.openrewrite.java.tree.JavaType;
import org.openrewrite.java.tree.TypeUtils;

import java.util.StringJoiner;

public class MigratePredicates extends Recipe {

    private static final String PREDICATES = "com.hazelcast.query.Predicates";
    private static final String TRUE_PREDICATE = "com.hazelcast.query.TruePredicate";

    private static final MethodMatcher NEW_PREDICATE_BUILDER = new MethodMatcher("com.hazelcast.query.PredicateBuilder <constructor>()");
    private static final MethodMatcher NEW_PAGING_PREDICATE = new MethodMatcher("com.hazelcast.query.PagingPredicate <constructor>(..)");
    private static final MethodMatcher NEW_PARTITION_PREDICATE = new MethodMatcher("com.hazelcast.query.PartitionPredicate <constructor>(Object, ..)");
    private static final MethodMatcher NEW_SQL_PREDICATE = new MethodMatcher("com.hazelcast.query.SqlPredicate <constructor>(String)");
    private static final MethodMatcher NEW_TRUE_PREDICATE = new MethodMatcher(TRUE_PREDICATE + " <constructor>()");
    private static final MethodMatcher NEW_FALSE_PREDICATE = new MethodMatcher("com.hazelcast.query.impl.FalsePredicate <constructor>()");

    @Getter
    final String displayName = "Create Hazelcast predicates with `Predicates`";

    @Getter
    final String description = "Hazelcast 4.0 turned `PredicateBuilder`, `PagingPredicate` and `PartitionPredicate` into interfaces and " +
            "moved `SqlPredicate`, `TruePredicate` and `FalsePredicate` into its implementation. Each is created with " +
            "a factory method of `Predicates` instead, such as `Predicates.newPredicateBuilder()`, " +
            "`Predicates.pagingPredicate(..)` and `Predicates.sql(..)`.";

    @Override
    public TreeVisitor<?, ExecutionContext> getVisitor() {
        return Preconditions.check(new UsesType<>("com.hazelcast.query..*", false), new JavaVisitor<ExecutionContext>() {
            @Override
            public J visitNewClass(J.NewClass newClass, ExecutionContext ctx) {
                J j = super.visitNewClass(newClass, ctx);
                if (!(j instanceof J.NewClass) || newClass.getBody() != null) {
                    return j;
                }
                J.NewClass n = (J.NewClass) j;
                if (NEW_PREDICATE_BUILDER.matches(newClass)) {
                    return factory("newPredicateBuilder", n, ctx);
                }
                if (NEW_PAGING_PREDICATE.matches(newClass) && !n.getArguments().isEmpty() && !(n.getArguments().get(0) instanceof J.Empty)) {
                    return factory("pagingPredicate", n, ctx);
                }
                if (NEW_PARTITION_PREDICATE.matches(newClass)) {
                    return factory("partitionPredicate", n, ctx);
                }
                if (NEW_SQL_PREDICATE.matches(newClass)) {
                    return factory("sql", n, ctx);
                }
                if (NEW_TRUE_PREDICATE.matches(newClass)) {
                    return factory("alwaysTrue", n, ctx);
                }
                if (NEW_FALSE_PREDICATE.matches(newClass)) {
                    return factory("alwaysFalse", n, ctx);
                }
                return n;
            }

            @Override
            public J visitFieldAccess(J.FieldAccess fieldAccess, ExecutionContext ctx) {
                J j = super.visitFieldAccess(fieldAccess, ctx);
                if (isTruePredicateInstance(fieldAccess.getName().getFieldType())) {
                    return alwaysTrue(fieldAccess, ctx);
                }
                return j;
            }

            @Override
            public J visitIdentifier(J.Identifier identifier, ExecutionContext ctx) {
                J j = super.visitIdentifier(identifier, ctx);
                if (isTruePredicateInstance(identifier.getFieldType()) &&
                    !(getCursor().getParentTreeCursor().getValue() instanceof J.FieldAccess) &&
                    !(getCursor().getParentTreeCursor().getValue() instanceof J.Import)) {
                    return alwaysTrue(identifier, ctx);
                }
                return j;
            }

            private String placeholder(JavaType type) {
                if (type instanceof JavaType.Primitive) {
                    return "#{any(" + ((JavaType.Primitive) type).getKeyword() + ")}";
                }
                if (TypeUtils.isAssignableTo("com.hazelcast.query.Predicate", type)) {
                    return "#{any(com.hazelcast.query.Predicate)}";
                }
                if (TypeUtils.isAssignableTo("java.util.Comparator", type)) {
                    return "#{any(java.util.Comparator)}";
                }
                return "#{any()}";
            }

            private boolean isTruePredicateInstance(JavaType.Variable field) {
                return field != null && "INSTANCE".equals(field.getName()) &&
                       TypeUtils.isOfClassType(field.getOwner(), TRUE_PREDICATE);
            }

            private J alwaysTrue(Expression instance, ExecutionContext ctx) {
                maybeRemoveImport(TRUE_PREDICATE);
                maybeRemoveImport(TRUE_PREDICATE + ".INSTANCE");
                maybeAddImport(PREDICATES);
                return JavaTemplate.builder("Predicates.alwaysTrue()")
                        .imports(PREDICATES)
                        .javaParser(Hazelcast5Parser.parser(ctx))
                        .build()
                        .apply(getCursor(), instance.getCoordinates().replace());
            }

            private J factory(String method, J.NewClass n, ExecutionContext ctx) {
                JavaType.FullyQualified type = TypeUtils.asFullyQualified(n.getType());
                if (type != null) {
                    maybeRemoveImport(type.getFullyQualifiedName());
                }
                maybeAddImport(PREDICATES);
                StringJoiner placeholders = new StringJoiner(", ");
                Object[] arguments = n.getArguments().stream().filter(a -> !(a instanceof J.Empty)).toArray();
                for (Object argument : arguments) {
                    placeholders.add(placeholder(((Expression) argument).getType()));
                }
                return JavaTemplate.builder("Predicates." + method + "(" + placeholders + ")")
                        .imports(PREDICATES)
                        .javaParser(Hazelcast5Parser.parser(ctx))
                        .build()
                        .apply(getCursor(), n.getCoordinates().replace(), arguments);
            }
        });
    }
}
