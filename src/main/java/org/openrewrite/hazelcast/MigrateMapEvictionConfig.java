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
import org.openrewrite.TreeVisitor;
import org.openrewrite.java.JavaTemplate;
import org.openrewrite.java.JavaVisitor;
import org.openrewrite.java.MethodMatcher;
import org.openrewrite.java.search.UsesMethod;
import org.openrewrite.java.search.UsesType;
import org.openrewrite.java.tree.Expression;
import org.openrewrite.java.tree.J;
import org.openrewrite.java.tree.JRightPadded;
import org.openrewrite.java.tree.Space;
import org.openrewrite.java.tree.TypeUtils;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

public class MigrateMapEvictionConfig extends Recipe {

    private static final String MAP_CONFIG = "com.hazelcast.config.MapConfig";
    private static final String MAX_SIZE_CONFIG = "com.hazelcast.config.MaxSizeConfig";
    private static final String EVICTION_CONFIG = "com.hazelcast.config.EvictionConfig";

    private static final MethodMatcher SET_MAX_SIZE_CONFIG = new MethodMatcher(MAP_CONFIG + " setMaxSizeConfig(" + MAX_SIZE_CONFIG + ")");
    private static final MethodMatcher GET_MAX_SIZE_CONFIG = new MethodMatcher(MAP_CONFIG + " getMaxSizeConfig()");
    private static final MethodMatcher SET_EVICTION_POLICY = new MethodMatcher(MAP_CONFIG + " setEvictionPolicy(..)");
    private static final MethodMatcher GET_EVICTION_POLICY = new MethodMatcher(MAP_CONFIG + " getEvictionPolicy()");
    private static final MethodMatcher SET_EVICTION_PERCENTAGE = new MethodMatcher(MAP_CONFIG + " setEvictionPercentage(int)");
    private static final MethodMatcher SET_MIN_EVICTION_CHECK_MILLIS = new MethodMatcher(MAP_CONFIG + " setMinEvictionCheckMillis(long)");
    private static final MethodMatcher SET_MAP_EVICTION_POLICY = new MethodMatcher(MAP_CONFIG + " setMapEvictionPolicy(..)");
    private static final MethodMatcher NEW_MAX_SIZE_CONFIG = new MethodMatcher(MAX_SIZE_CONFIG + " <constructor>(..)");
    private static final MethodMatcher NEW_EVICTION_CONFIG = new MethodMatcher(EVICTION_CONFIG + " <constructor>(int, ..)");
    private static final MethodMatcher SET_MAXIMUM_SIZE_POLICY = new MethodMatcher(EVICTION_CONFIG + " setMaximumSizePolicy(..)");
    private static final MethodMatcher GET_MAXIMUM_SIZE_POLICY = new MethodMatcher(EVICTION_CONFIG + " getMaximumSizePolicy()");

    @Getter
    final String displayName = "Move Hazelcast map eviction settings to `EvictionConfig`";

    @Getter
    final String description = "Hazelcast 4.0 removed `MaxSizeConfig` and `MapConfig.setEvictionPolicy(..)`, and configures a map's " +
            "eviction policy, maximum size and maximum size policy on the map's `EvictionConfig`. It also removed " +
            "`setEvictionPercentage(..)` and `setMinEvictionCheckMillis(..)`, which no longer have an effect, so " +
            "those calls are dropped. `EvictionConfig.setMaximumSizePolicy(..)` became `setMaxSizePolicy(..)`. In a " +
            "chain that builds a new `MapConfig`, or that sets both the eviction policy and the maximum size, the " +
            "eviction settings become one `setEvictionConfig(..)` that keeps the defaults of a new map for what the " +
            "chain does not set.";

    @Override
    public TreeVisitor<?, ExecutionContext> getVisitor() {
        return Preconditions.check(
                Preconditions.or(
                        new UsesType<>(MAP_CONFIG, false),
                        new UsesType<>(EVICTION_CONFIG, false),
                        new UsesType<>(MAX_SIZE_CONFIG, false),
                        // A map configuration that `config.getMapConfig(..)` returns names no type
                        new UsesMethod<>(MAP_CONFIG + " *(..)")),
                new JavaVisitor<ExecutionContext>() {

                    @Override
                    public J visitNewClass(J.NewClass newClass, ExecutionContext ctx) {
                        J j = super.visitNewClass(newClass, ctx);
                        if (!(j instanceof J.NewClass)) {
                            return j;
                        }
                        J.NewClass n = (J.NewClass) j;
                        if (NEW_MAX_SIZE_CONFIG.matches(n) && !isArgumentOfSetMaxSizeConfig()) {
                            List<Expression> args = n.getArguments();
                            if (args.size() == 2) {
                                return template("new EvictionConfig().setSize(#{any(int)}).setMaxSizePolicy(#{any(com.hazelcast.config.MaxSizePolicy)})", ctx)
                                        .apply(getCursor(), n.getCoordinates().replace(), args.get(0), args.get(1));
                            }
                            if (args.isEmpty() || args.get(0) instanceof J.Empty) {
                                return template("new EvictionConfig()", ctx).apply(getCursor(), n.getCoordinates().replace());
                            }
                        } else if (NEW_EVICTION_CONFIG.matches(n) && n.getArguments().size() == 3) {
                            List<Expression> args = n.getArguments();
                            String third = isEvictionPolicy(args.get(2)) ?
                                    ".setEvictionPolicy(#{any(com.hazelcast.config.EvictionPolicy)})" :
                                    ".setComparatorClassName(#{any(java.lang.String)})";
                            if (!isEvictionPolicy(args.get(2)) && !isString(args.get(2))) {
                                return n;
                            }
                            maybeAddImport("com.hazelcast.config.EvictionConfig");
                            return template("new EvictionConfig().setSize(#{any(int)}).setMaxSizePolicy(#{any(com.hazelcast.config.MaxSizePolicy)})" + third, ctx)
                                    .apply(getCursor(), n.getCoordinates().replace(), args.get(0), args.get(1), args.get(2));
                        }
                        return n;
                    }

                    private boolean isArgumentOfSetMaxSizeConfig() {
                        Object parent = getCursor().getParentTreeCursor().getValue();
                        return parent instanceof J.MethodInvocation && SET_MAX_SIZE_CONFIG.matches((J.MethodInvocation) parent);
                    }

                    @Override
                    public @Nullable J visitMethodInvocation(J.MethodInvocation method, ExecutionContext ctx) {
                        J j = super.visitMethodInvocation(method, ctx);
                        if (!(j instanceof J.MethodInvocation)) {
                            return j;
                        }
                        J.MethodInvocation m = (J.MethodInvocation) j;
                        Expression select = m.getSelect();
                        if (select == null) {
                            return m;
                        }
                        boolean statement = Invocations.isStatement(getCursor());
                        if (SET_MAX_SIZE_CONFIG.matches(m) && statement) {
                            maybeRemoveImport(MAX_SIZE_CONFIG);
                            Expression argument = m.getArguments().get(0);
                            if (argument instanceof J.NewClass && NEW_MAX_SIZE_CONFIG.matches(argument)) {
                                List<Expression> args = ((J.NewClass) argument).getArguments();
                                if (args.size() == 2) {
                                    return template("#{any(com.hazelcast.config.MapConfig)}.getEvictionConfig().setSize(#{any(int)}).setMaxSizePolicy(#{any(com.hazelcast.config.MaxSizePolicy)})", ctx)
                                            .apply(updateCursor(m), m.getCoordinates().replace(), select.withPrefix(Space.EMPTY), args.get(0), args.get(1));
                                }
                                return m;
                            }
                            return template("#{any(com.hazelcast.config.MapConfig)}.getEvictionConfig().setSize(#{any(com.hazelcast.config.EvictionConfig)}.getSize()).setMaxSizePolicy(#{any(com.hazelcast.config.EvictionConfig)}.getMaxSizePolicy())", ctx)
                                    .apply(updateCursor(m), m.getCoordinates().replace(), select.withPrefix(Space.EMPTY), argument, argument);
                        }
                        if ((!statement || earlierSetEvictionConfig(select) != null) &&
                            (SET_EVICTION_POLICY.matches(m) || SET_MAX_SIZE_CONFIG.matches(m)) &&
                            (buildsNewMapConfig(select) || setsPolicyAndSize(outermostCall()))) {
                            J chained = evictionConfigInChain(m, select, ctx);
                            if (chained != null) {
                                return chained;
                            }
                        }
                        if (SET_EVICTION_POLICY.matches(m) && statement) {
                            return template("#{any(com.hazelcast.config.MapConfig)}.getEvictionConfig().setEvictionPolicy(#{any(com.hazelcast.config.EvictionPolicy)})", ctx)
                                    .apply(updateCursor(m), m.getCoordinates().replace(), select.withPrefix(Space.EMPTY), m.getArguments().get(0));
                        }
                        if (GET_EVICTION_POLICY.matches(m)) {
                            return template("#{any(com.hazelcast.config.MapConfig)}.getEvictionConfig().getEvictionPolicy()", ctx)
                                    .apply(updateCursor(m), m.getCoordinates().replace(), select.withPrefix(Space.EMPTY));
                        }
                        if (GET_MAX_SIZE_CONFIG.matches(m)) {
                            return template("#{any(com.hazelcast.config.MapConfig)}.getEvictionConfig()", ctx)
                                    .apply(updateCursor(m), m.getCoordinates().replace(), select.withPrefix(Space.EMPTY));
                        }
                        if (SET_MAXIMUM_SIZE_POLICY.matches(m)) {
                            return template("#{any(com.hazelcast.config.EvictionConfig)}.setMaxSizePolicy(#{any(com.hazelcast.config.MaxSizePolicy)})", ctx)
                                    .apply(updateCursor(m), m.getCoordinates().replace(), select.withPrefix(Space.EMPTY), m.getArguments().get(0));
                        }
                        if (GET_MAXIMUM_SIZE_POLICY.matches(m)) {
                            return template("#{any(com.hazelcast.config.EvictionConfig)}.getMaxSizePolicy()", ctx)
                                    .apply(updateCursor(m), m.getCoordinates().replace(), select.withPrefix(Space.EMPTY));
                        }
                        if (SET_EVICTION_PERCENTAGE.matches(m) || SET_MIN_EVICTION_CHECK_MILLIS.matches(m) || SET_MAP_EVICTION_POLICY.matches(m)) {
                            if (getCursor().getParentTreeCursor().getValue() instanceof J.Block) {
                                return null;
                            }
                            return Invocations.unwrap(m);
                        }
                        return m;
                    }

                    /**
                     * A chain that builds a new map configuration, as in {@code new MapConfig("name").setBackupCount(1)
                     * .setEvictionPolicy(EvictionPolicy.LRU)}, can't call {@code getEvictionConfig()} and go on, so the
                     * eviction settings become one {@code setEvictionConfig(..)}. What the chain does not set keeps the
                     * default a new map configuration has, which is the same in Hazelcast 3 and 5.
                     */
                    private @Nullable J evictionConfigInChain(J.MethodInvocation m, Expression select, ExecutionContext ctx) {
                        Expression policy = null;
                        Expression maxSizePolicy = null;
                        Expression size = null;
                        J.MethodInvocation earlier = earlierSetEvictionConfig(select);
                        if (earlier != null) {
                            Expression builder = earlier.getArguments().get(0);
                            while (builder instanceof J.MethodInvocation) {
                                J.MethodInvocation setter = (J.MethodInvocation) builder;
                                Expression value = setter.getArguments().get(0);
                                // The outermost call is the one made last, so it wins
                                if ("setEvictionPolicy".equals(setter.getSimpleName())) {
                                    policy = policy == null ? value : policy;
                                } else if ("setMaxSizePolicy".equals(setter.getSimpleName())) {
                                    maxSizePolicy = maxSizePolicy == null ? value : maxSizePolicy;
                                } else if ("setSize".equals(setter.getSimpleName())) {
                                    size = size == null ? value : size;
                                } else {
                                    return null;
                                }
                                builder = setter.getSelect();
                            }
                            if (!(builder instanceof J.NewClass) || !TypeUtils.isOfClassType(builder.getType(), EVICTION_CONFIG)) {
                                return null;
                            }
                        }
                        if (SET_EVICTION_POLICY.matches(m)) {
                            policy = m.getArguments().get(0);
                        } else {
                            Expression argument = m.getArguments().get(0);
                            if (!(argument instanceof J.NewClass) || !NEW_MAX_SIZE_CONFIG.matches(argument)) {
                                return null;
                            }
                            List<Expression> args = ((J.NewClass) argument).getArguments();
                            if (args.size() == 2) {
                                size = args.get(0);
                                maxSizePolicy = args.get(1);
                            } else if (!args.isEmpty() && !(args.get(0) instanceof J.Empty)) {
                                return null;
                            }
                            maybeRemoveImport(MAX_SIZE_CONFIG);
                        }

                        List<Object> parameters = new ArrayList<>();
                        String evictionConfig = "new EvictionConfig()" +
                                                ".setEvictionPolicy(" + placeholder(policy, "com.hazelcast.config.EvictionPolicy", "DEFAULT_EVICTION_POLICY", parameters) + ")" +
                                                ".setMaxSizePolicy(" + placeholder(maxSizePolicy, "com.hazelcast.config.MaxSizePolicy", "DEFAULT_MAX_SIZE_POLICY", parameters) + ")" +
                                                ".setSize(" + placeholder(size, "int", "DEFAULT_MAX_SIZE", parameters) + ")";
                        if (earlier != null) {
                            Expression builder = earlier.getArguments().get(0);
                            Expression rebuilt = template(evictionConfig, ctx)
                                    .apply(new Cursor(getCursor(), builder), builder.getCoordinates().replace(), parameters.toArray());
                            J.MethodInvocation replacement = earlier.withArguments(Collections.singletonList(rebuilt));
                            return replaceInChain(select, earlier, replacement).withPrefix(m.getPrefix());
                        }
                        parameters.add(0, select.withPrefix(Space.EMPTY));
                        J.MethodInvocation chained = template("#{any(com.hazelcast.config.MapConfig)}.setEvictionConfig(" + evictionConfig + ")", ctx)
                                .apply(updateCursor(m), m.getCoordinates().replace(), parameters.toArray());
                        JRightPadded<Expression> receiver = chained.getPadding().getSelect();
                        JRightPadded<Expression> original = m.getPadding().getSelect();
                        if (receiver != null && original != null) {
                            chained = chained.getPadding().withSelect(receiver.withAfter(original.getAfter()));
                        }
                        return chained.withPrefix(m.getPrefix());
                    }

                    /**
                     * The last call of the chain the visited call is part of, as it was before this recipe visited it.
                     */
                    private J.MethodInvocation outermostCall() {
                        Object call = getCursor().getValue();
                        Cursor parent = getCursor().getParentTreeCursor();
                        while (parent.getValue() instanceof J.MethodInvocation &&
                               ((J.MethodInvocation) parent.getValue()).getSelect() == call) {
                            call = parent.getValue();
                            parent = parent.getParentTreeCursor();
                        }
                        return (J.MethodInvocation) call;
                    }

                    private String placeholder(@Nullable Expression value, String type, String mapConfigDefault, List<Object> parameters) {
                        if (value == null) {
                            maybeAddImport(MAP_CONFIG);
                            return "MapConfig." + mapConfigDefault;
                        }
                        parameters.add(value.withPrefix(Space.EMPTY));
                        return "#{any(" + type + ")}";
                    }

                    private boolean isEvictionPolicy(Expression e) {
                        // Early Hazelcast 3 releases nested the policy in `MapConfig`
                        return TypeUtils.isOfClassType(e.getType(), "com.hazelcast.config.EvictionPolicy") ||
                               TypeUtils.isOfClassType(e.getType(), MAP_CONFIG + "$EvictionPolicy");
                    }

                    private boolean isString(Expression e) {
                        return TypeUtils.isString(e.getType());
                    }

                    private JavaTemplate template(String code, ExecutionContext ctx) {
                        maybeAddImport("com.hazelcast.config.EvictionConfig");
                        return JavaTemplate.builder(code)
                                .imports("com.hazelcast.config.EvictionConfig", MAP_CONFIG)
                                .javaParser(Hazelcast5Parser.parser(ctx))
                                .build();
                    }
                });
    }

    private static boolean buildsNewMapConfig(Expression select) {
        Expression receiver = select;
        while (receiver instanceof J.MethodInvocation) {
            receiver = ((J.MethodInvocation) receiver).getSelect();
        }
        return receiver instanceof J.NewClass && TypeUtils.isOfClassType(receiver.getType(), MAP_CONFIG);
    }

    /**
     * Whether a chain sets both the eviction policy and the maximum size, so that one {@code setEvictionConfig(..)}
     * keeps nothing of the eviction configuration the map had, even when the chain does not build the map
     * configuration itself.
     */
    private static boolean setsPolicyAndSize(J.MethodInvocation outermost) {
        boolean policy = false;
        boolean size = false;
        Expression receiver = outermost;
        while (receiver instanceof J.MethodInvocation) {
            J.MethodInvocation call = (J.MethodInvocation) receiver;
            if (SET_EVICTION_POLICY.matches(call)) {
                policy = true;
            } else if (SET_MAX_SIZE_CONFIG.matches(call) && call.getArguments().get(0) instanceof J.NewClass &&
                       ((J.NewClass) call.getArguments().get(0)).getArguments().size() == 2) {
                size = true;
            }
            receiver = call.getSelect();
        }
        return policy && size;
    }

    /**
     * The {@code setEvictionConfig(..)} an earlier call of this recipe made in the chain. Hazelcast 3 had no such
     * method on {@code MapConfig}.
     */
    private static J.@Nullable MethodInvocation earlierSetEvictionConfig(Expression select) {
        Expression receiver = select;
        while (receiver instanceof J.MethodInvocation) {
            J.MethodInvocation call = (J.MethodInvocation) receiver;
            if ("setEvictionConfig".equals(call.getSimpleName()) && call.getArguments().size() == 1) {
                return call;
            }
            receiver = call.getSelect();
        }
        return null;
    }

    private static Expression replaceInChain(Expression chain, J.MethodInvocation target, J.MethodInvocation replacement) {
        if (chain == target) {
            return replacement;
        }
        if (chain instanceof J.MethodInvocation) {
            J.MethodInvocation call = (J.MethodInvocation) chain;
            Expression select = call.getSelect();
            return select == null ? call : call.withSelect(replaceInChain(select, target, replacement));
        }
        return chain;
    }
}
