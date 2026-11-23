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
import org.openrewrite.java.search.UsesMethod;
import org.openrewrite.java.tree.Expression;
import org.openrewrite.java.tree.J;

public class MigrateIndexConfig extends Recipe {

    private static final String MAP_INDEX_CONFIG = "com.hazelcast.config.MapIndexConfig";
    private static final MethodMatcher NEW_MAP_INDEX_CONFIG = new MethodMatcher(MAP_INDEX_CONFIG + " <constructor>(String, boolean)");
    private static final MethodMatcher NEW_EMPTY_MAP_INDEX_CONFIG = new MethodMatcher(MAP_INDEX_CONFIG + " <constructor>()");
    private static final MethodMatcher SET_ATTRIBUTE = new MethodMatcher(MAP_INDEX_CONFIG + " setAttribute(String)");
    private static final MethodMatcher SET_ORDERED = new MethodMatcher(MAP_INDEX_CONFIG + " setOrdered(boolean)");
    private static final MethodMatcher ADD_INDEX = new MethodMatcher("com.hazelcast.core.IMap addIndex(String, boolean)", true);

    @Getter
    final String displayName = "Use `IndexConfig` for Hazelcast map indexes";

    @Getter
    final String description = "Hazelcast 4.0 replaced `MapIndexConfig`, which took an attribute and whether the index is ordered, with " +
            "`IndexConfig`, which takes an `IndexType` and the attributes. `IMap.addIndex(attribute, ordered)` became " +
            "`IMap.addIndex(type, attributes...)` in the same way. An ordered index is `IndexType.SORTED`, and an " +
            "unordered one `IndexType.HASH`.";

    @Override
    public TreeVisitor<?, ExecutionContext> getVisitor() {
        return Preconditions.check(Preconditions.or(
                        new UsesMethod<>(NEW_MAP_INDEX_CONFIG),
                        new UsesMethod<>(NEW_EMPTY_MAP_INDEX_CONFIG),
                        new UsesMethod<>(SET_ATTRIBUTE),
                        new UsesMethod<>(SET_ORDERED),
                        new UsesMethod<>(ADD_INDEX)),
                new JavaVisitor<ExecutionContext>() {
                    @Override
                    public J visitNewClass(J.NewClass newClass, ExecutionContext ctx) {
                        J j = super.visitNewClass(newClass, ctx);
                        if (!(j instanceof J.NewClass)) {
                            return j;
                        }
                        J.NewClass n = (J.NewClass) j;
                        if (NEW_MAP_INDEX_CONFIG.matches(newClass)) {
                            maybeRemoveImport(MAP_INDEX_CONFIG);
                            maybeAddImport("com.hazelcast.config.IndexConfig");
                            maybeAddImport("com.hazelcast.config.IndexType");
                            Expression ordered = n.getArguments().get(1);
                            return JavaTemplate.builder("new IndexConfig(" + indexType(ordered) + ", #{any(String)})")
                                    .imports("com.hazelcast.config.IndexConfig", "com.hazelcast.config.IndexType")
                                    .javaParser(Hazelcast5Parser.parser(ctx))
                                    .build()
                                    .apply(getCursor(), n.getCoordinates().replace(), indexTypeArguments(n.getArguments().get(0), ordered));
                        }
                        if (NEW_EMPTY_MAP_INDEX_CONFIG.matches(newClass)) {
                            maybeRemoveImport(MAP_INDEX_CONFIG);
                            maybeAddImport("com.hazelcast.config.IndexConfig");
                            return JavaTemplate.builder("new IndexConfig()")
                                    .imports("com.hazelcast.config.IndexConfig")
                                    .javaParser(Hazelcast5Parser.parser(ctx))
                                    .build()
                                    .apply(getCursor(), n.getCoordinates().replace());
                        }
                        return n;
                    }

                    @Override
                    public J visitMethodInvocation(J.MethodInvocation method, ExecutionContext ctx) {
                        J j = super.visitMethodInvocation(method, ctx);
                        if (!(j instanceof J.MethodInvocation)) {
                            return j;
                        }
                        J.MethodInvocation m = (J.MethodInvocation) j;
                        if (SET_ATTRIBUTE.matches(method)) {
                            return m.withName(m.getName().withSimpleName("addAttribute"))
                                    .withMethodType(m.getMethodType() == null ? null : m.getMethodType().withName("addAttribute"));
                        }
                        if (SET_ORDERED.matches(method) && m.getSelect() != null) {
                            maybeAddImport("com.hazelcast.config.IndexType");
                            Expression ordered = m.getArguments().get(0);
                            return JavaTemplate.builder("#{any(com.hazelcast.config.IndexConfig)}.setType(" + indexType(ordered) + ")")
                                    .imports("com.hazelcast.config.IndexType")
                                    .javaParser(Hazelcast5Parser.parser(ctx))
                                    .build()
                                    .apply(getCursor(), m.getCoordinates().replace(), isLiteral(ordered) ?
                                            new Object[]{m.getSelect()} : new Object[]{m.getSelect(), ordered});
                        }
                        if (ADD_INDEX.matches(method) && m.getSelect() != null) {
                            maybeAddImport("com.hazelcast.config.IndexType");
                            Expression ordered = m.getArguments().get(1);
                            return JavaTemplate.builder("#{any(com.hazelcast.map.IMap)}.addIndex(" + indexType(ordered) + ", #{any(String)})")
                                    .imports("com.hazelcast.config.IndexType")
                                    .javaParser(Hazelcast5Parser.parser(ctx))
                                    .build()
                                    .apply(getCursor(), m.getCoordinates().replace(),
                                            prepend(m.getSelect(), indexTypeArguments(m.getArguments().get(0), ordered)));
                        }
                        return m;
                    }
                });
    }

    /**
     * {@code IndexType.SORTED} or {@code IndexType.HASH} when whether the index is ordered is a literal, and a
     * conditional on it otherwise.
     */
    private static boolean isLiteral(Expression ordered) {
        return ordered instanceof J.Literal && ((J.Literal) ordered).getValue() instanceof Boolean;
    }

    private static String indexType(Expression ordered) {
        if (isLiteral(ordered)) {
            return (Boolean) ((J.Literal) ordered).getValue() ? "IndexType.SORTED" : "IndexType.HASH";
        }
        return "#{any(boolean)} ? IndexType.SORTED : IndexType.HASH";
    }

    private static Object[] indexTypeArguments(Expression first, Expression ordered) {
        if (isLiteral(ordered)) {
            return new Object[]{first};
        }
        // The conditional comes before the attribute in each template
        return new Object[]{ordered, first};
    }

    private static Object[] prepend(Expression first, Object[] rest) {
        Object[] all = new Object[rest.length + 1];
        all[0] = first;
        System.arraycopy(rest, 0, all, 1, rest.length);
        return all;
    }
}
