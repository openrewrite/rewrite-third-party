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

import java.util.HashMap;
import java.util.Map;

public class MigrateMergePolicies extends Recipe {

    private static final MethodMatcher MAP_SET_MERGE_POLICY = new MethodMatcher("com.hazelcast.config.MapConfig setMergePolicy(String)");
    private static final MethodMatcher REPLICATED_MAP_SET_MERGE_POLICY = new MethodMatcher("com.hazelcast.config.ReplicatedMapConfig setMergePolicy(String)");

    /**
     * The Hazelcast 3 merge policies of maps and replicated maps, and the policy that replaced each in Hazelcast 4.0.
     */
    private static final Map<String, String> POLICIES = new HashMap<>();

    static {
        for (String structure : new String[]{"map", "replicatedmap"}) {
            String oldPackage = "com.hazelcast." + structure + ".merge.";
            POLICIES.put(oldPackage + "PutIfAbsentMapMergePolicy", "com.hazelcast.spi.merge.PutIfAbsentMergePolicy");
            POLICIES.put(oldPackage + "PassThroughMergePolicy", "com.hazelcast.spi.merge.PassThroughMergePolicy");
            POLICIES.put(oldPackage + "HigherHitsMapMergePolicy", "com.hazelcast.spi.merge.HigherHitsMergePolicy");
            POLICIES.put(oldPackage + "LatestUpdateMapMergePolicy", "com.hazelcast.spi.merge.LatestUpdateMergePolicy");
        }
    }

    @Getter
    final String displayName = "Use `MergePolicyConfig` for Hazelcast map merge policies";

    @Getter
    final String description = "Hazelcast 4.0 removed `MapConfig.setMergePolicy(String)` and `ReplicatedMapConfig.setMergePolicy(String)` " +
            "and the merge policies of `com.hazelcast.map.merge` and `com.hazelcast.replicatedmap.merge`. The policy " +
            "is set on the `MergePolicyConfig` instead, and one of the old policies by the name of the " +
            "`com.hazelcast.spi.merge` policy that replaced it, such as `PutIfAbsentMergePolicy`.";

    @Override
    public TreeVisitor<?, ExecutionContext> getVisitor() {
        return Preconditions.check(Preconditions.or(
                        new UsesMethod<>(MAP_SET_MERGE_POLICY),
                        new UsesMethod<>(REPLICATED_MAP_SET_MERGE_POLICY)),
                new JavaVisitor<ExecutionContext>() {
                    @Override
                    public J visitMethodInvocation(J.MethodInvocation method, ExecutionContext ctx) {
                        J j = super.visitMethodInvocation(method, ctx);
                        if (!(j instanceof J.MethodInvocation)) {
                            return j;
                        }
                        J.MethodInvocation m = (J.MethodInvocation) j;
                        boolean map = MAP_SET_MERGE_POLICY.matches(method);
                        if (!map && !REPLICATED_MAP_SET_MERGE_POLICY.matches(method) ||
                            m.getSelect() == null || !Invocations.isStatement(getCursor())) {
                            return m;
                        }
                        Expression policy = m.getArguments().get(0);
                        if (policy instanceof J.Literal && ((J.Literal) policy).getValue() instanceof String) {
                            String replacement = POLICIES.get((String) ((J.Literal) policy).getValue());
                            if (replacement != null) {
                                policy = ((J.Literal) policy).withValue(replacement).withValueSource("\"" + replacement + "\"");
                            }
                        }
                        String config = map ? "com.hazelcast.config.MapConfig" : "com.hazelcast.config.ReplicatedMapConfig";
                        return JavaTemplate.builder("#{any(" + config + ")}.getMergePolicyConfig().setPolicy(#{any(String)})")
                                .javaParser(Hazelcast5Parser.parser(ctx))
                                .build()
                                .apply(getCursor(), m.getCoordinates().replace(), m.getSelect(), policy);
                    }
                });
    }
}
