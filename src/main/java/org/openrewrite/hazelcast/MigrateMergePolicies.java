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
import org.openrewrite.java.tree.JavaType;
import org.openrewrite.java.tree.TypeUtils;

public class MigrateMergePolicies extends Recipe {

    private static final String MAP_CONFIG = "com.hazelcast.config.MapConfig";
    private static final MethodMatcher MAP_SET_MERGE_POLICY = new MethodMatcher(MAP_CONFIG + " setMergePolicy(String)");
    private static final MethodMatcher REPLICATED_MAP_SET_MERGE_POLICY = new MethodMatcher("com.hazelcast.config.ReplicatedMapConfig setMergePolicy(String)");
    private static final MethodMatcher MAP_GET_MERGE_POLICY_CONFIG = new MethodMatcher(MAP_CONFIG + " getMergePolicyConfig()");
    private static final MethodMatcher MAP_SET_MERGE_POLICY_CONFIG = new MethodMatcher(MAP_CONFIG + " setMergePolicyConfig(com.hazelcast.config.MergePolicyConfig)");
    private static final MethodMatcher SET_POLICY = new MethodMatcher("com.hazelcast.config.MergePolicyConfig setPolicy(String)");
    private static final MethodMatcher SET_PER_ENTRY_STATS_ENABLED = new MethodMatcher(MAP_CONFIG + " setPerEntryStatsEnabled(boolean)");

    @Getter
    final String displayName = "Use `MergePolicyConfig` for Hazelcast map merge policies";

    @Getter
    final String description = "Hazelcast 4.0 removed `MapConfig.setMergePolicy(String)` and `ReplicatedMapConfig.setMergePolicy(String)` " +
            "and the merge policies of `com.hazelcast.map.merge` and `com.hazelcast.replicatedmap.merge`. The policy " +
            "is set on the `MergePolicyConfig` instead, and one of the old policies by the name of the " +
            "`com.hazelcast.spi.merge` policy that replaced it, such as `PutIfAbsentMergePolicy`. A map whose policy " +
            "compares entries by their statistics, such as `LatestUpdateMergePolicy`, gets its per-entry statistics " +
            "enabled, since Hazelcast 3 always kept them and Hazelcast 5 refuses the policy without them.";

    @Override
    public TreeVisitor<?, ExecutionContext> getVisitor() {
        return Preconditions.check(Preconditions.or(
                        new UsesMethod<>(MAP_SET_MERGE_POLICY),
                        new UsesMethod<>(REPLICATED_MAP_SET_MERGE_POLICY),
                        new UsesMethod<>(MAP_GET_MERGE_POLICY_CONFIG),
                        new UsesMethod<>(MAP_SET_MERGE_POLICY_CONFIG)),
                new JavaVisitor<ExecutionContext>() {
                    @Override
                    public J visitMethodInvocation(J.MethodInvocation method, ExecutionContext ctx) {
                        J j = super.visitMethodInvocation(method, ctx);
                        if (!(j instanceof J.MethodInvocation)) {
                            return j;
                        }
                        J.MethodInvocation m = (J.MethodInvocation) j;
                        if (MAP_SET_MERGE_POLICY.matches(method) || REPLICATED_MAP_SET_MERGE_POLICY.matches(method)) {
                            return setMergePolicy(m, MAP_SET_MERGE_POLICY.matches(method), ctx);
                        }
                        // `mapConfig.getMergePolicyConfig().setPolicy(policy)`, which Hazelcast 3.10 added
                        if (SET_POLICY.matches(method) && m.getSelect() instanceof J.MethodInvocation &&
                            MAP_GET_MERGE_POLICY_CONFIG.matches(m.getSelect())) {
                            Expression mapConfig = ((J.MethodInvocation) m.getSelect()).getSelect();
                            if (mapConfig != null && !SET_PER_ENTRY_STATS_ENABLED.matches(mapConfig) &&
                                MergePolicies.comparesEntryStatistics(policyName(m.getArguments().get(0)))) {
                                return JavaTemplate.builder("#{any(" + MAP_CONFIG + ")}.setPerEntryStatsEnabled(true).getMergePolicyConfig().setPolicy(#{any(String)})")
                                        .javaParser(Hazelcast5Parser.parser(ctx))
                                        .build()
                                        .apply(getCursor(), m.getCoordinates().replace(), mapConfig, m.getArguments().get(0));
                            }
                        }
                        // `mapConfig.setMergePolicyConfig(new MergePolicyConfig(policy, batchSize))`
                        if (MAP_SET_MERGE_POLICY_CONFIG.matches(method) && m.getSelect() != null &&
                            !SET_PER_ENTRY_STATS_ENABLED.matches(m.getSelect()) &&
                            m.getArguments().get(0) instanceof J.NewClass) {
                            J.NewClass config = (J.NewClass) m.getArguments().get(0);
                            if (config.getArguments().size() > 1 &&
                                MergePolicies.comparesEntryStatistics(policyName(config.getArguments().get(0)))) {
                                return JavaTemplate.builder("#{any(" + MAP_CONFIG + ")}.setPerEntryStatsEnabled(true).setMergePolicyConfig(#{any(com.hazelcast.config.MergePolicyConfig)})")
                                        .javaParser(Hazelcast5Parser.parser(ctx))
                                        .build()
                                        .apply(getCursor(), m.getCoordinates().replace(), m.getSelect(), config);
                            }
                        }
                        return m;
                    }

                    private J setMergePolicy(J.MethodInvocation m, boolean map, ExecutionContext ctx) {
                        if (m.getSelect() == null || !Invocations.isStatement(getCursor())) {
                            return m;
                        }
                        Expression policy = m.getArguments().get(0);
                        if (policy instanceof J.Literal && ((J.Literal) policy).getValue() instanceof String) {
                            String replacement = MergePolicies.REPLACEMENTS.get((String) ((J.Literal) policy).getValue());
                            if (replacement != null) {
                                policy = ((J.Literal) policy).withValue(replacement).withValueSource("\"" + replacement + "\"");
                            }
                        }
                        String template = map ?
                                "#{any(" + MAP_CONFIG + ")}" +
                                (MergePolicies.comparesEntryStatistics(policyName(policy)) ? ".setPerEntryStatsEnabled(true)" : "") +
                                ".getMergePolicyConfig().setPolicy(#{any(String)})" :
                                "#{any(com.hazelcast.config.ReplicatedMapConfig)}.getMergePolicyConfig().setPolicy(#{any(String)})";
                        return JavaTemplate.builder(template)
                                .javaParser(Hazelcast5Parser.parser(ctx))
                                .build()
                                .apply(getCursor(), m.getCoordinates().replace(), m.getSelect(), policy);
                    }
                });
    }

    /**
     * @return the class name a policy is given by, as a string literal or as {@code SomePolicy.class.getName()}.
     */
    private static @Nullable String policyName(Expression policy) {
        if (policy instanceof J.Literal && ((J.Literal) policy).getValue() instanceof String) {
            return (String) ((J.Literal) policy).getValue();
        }
        if (policy instanceof J.MethodInvocation && "getName".equals(((J.MethodInvocation) policy).getSimpleName()) &&
            ((J.MethodInvocation) policy).getSelect() instanceof J.FieldAccess) {
            J.FieldAccess classLiteral = (J.FieldAccess) ((J.MethodInvocation) policy).getSelect();
            JavaType.FullyQualified type = TypeUtils.asFullyQualified(classLiteral.getTarget().getType());
            if ("class".equals(classLiteral.getSimpleName()) && type != null) {
                return type.getFullyQualifiedName();
            }
        }
        return null;
    }
}
