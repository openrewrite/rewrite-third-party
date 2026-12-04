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
import org.openrewrite.java.tree.J;

import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;

public class MigrateMemberAttributes extends Recipe {

    private static final String MEMBER = "com.hazelcast.core.Member";
    private static final String MEMBER_ATTRIBUTE_CONFIG = "com.hazelcast.config.MemberAttributeConfig";

    /**
     * The wrapper type whose {@code valueOf(String)} turns an attribute back into the type of each typed getter.
     */
    private static final Map<String, String> PARSERS = new HashMap<>();

    static {
        PARSERS.put("Boolean", "Boolean");
        PARSERS.put("Byte", "Byte");
        PARSERS.put("Short", "Short");
        PARSERS.put("Int", "Integer");
        PARSERS.put("Long", "Long");
        PARSERS.put("Float", "Float");
        PARSERS.put("Double", "Double");
    }

    private static final MethodMatcher MEMBER_GET_STRING = new MethodMatcher(MEMBER + " getStringAttribute(String)", true);
    private static final MethodMatcher MEMBER_GET_TYPED = new MethodMatcher(MEMBER + " get*Attribute(String)", true);
    private static final MethodMatcher CONFIG_GET_STRING = new MethodMatcher(MEMBER_ATTRIBUTE_CONFIG + " getStringAttribute(String)");
    private static final MethodMatcher CONFIG_GET_TYPED = new MethodMatcher(MEMBER_ATTRIBUTE_CONFIG + " get*Attribute(String)");
    private static final MethodMatcher CONFIG_SET_STRING = new MethodMatcher(MEMBER_ATTRIBUTE_CONFIG + " setStringAttribute(String, String)");
    private static final MethodMatcher CONFIG_SET_TYPED = new MethodMatcher(MEMBER_ATTRIBUTE_CONFIG + " set*Attribute(String, *)");
    private static final MethodMatcher CONFIG_REMOVE = new MethodMatcher(MEMBER_ATTRIBUTE_CONFIG + " remove*Attribute(String)");

    @Getter
    final String displayName = "Use `String` member attributes";

    @Getter
    final String description = "Hazelcast 4.0 keeps member attributes as strings only. `getStringAttribute` and `setStringAttribute` " +
            "become `getAttribute` and `setAttribute`, a typed attribute such as `setBooleanAttribute(key, value)` is " +
            "set as `String.valueOf(value)`, and read back with the wrapper's `valueOf`, such as " +
            "`Boolean.valueOf(member.getAttribute(key))`.";

    @Override
    public TreeVisitor<?, ExecutionContext> getVisitor() {
        return Preconditions.check(Preconditions.or(
                        new UsesMethod<>(MEMBER_GET_TYPED),
                        new UsesMethod<>(CONFIG_GET_TYPED),
                        new UsesMethod<>(CONFIG_SET_TYPED),
                        new UsesMethod<>(CONFIG_REMOVE)),
                new JavaVisitor<ExecutionContext>() {
                    @Override
                    public J visitMethodInvocation(J.MethodInvocation method, ExecutionContext ctx) {
                        J j = super.visitMethodInvocation(method, ctx);
                        if (!(j instanceof J.MethodInvocation) || method.getSelect() == null) {
                            return j;
                        }
                        J.MethodInvocation m = (J.MethodInvocation) j;
                        String name = m.getSimpleName();
                        if (MEMBER_GET_STRING.matches(method) || CONFIG_GET_STRING.matches(method) ||
                            CONFIG_SET_STRING.matches(method)) {
                            return m.withName(m.getName().withSimpleName(name.replace("String", "")))
                                    .withMethodType(m.getMethodType() == null ? null :
                                            m.getMethodType().withName(name.replace("String", "")));
                        }
                        if (CONFIG_REMOVE.matches(method)) {
                            return m.withName(m.getName().withSimpleName("removeAttribute"))
                                    .withMethodType(m.getMethodType() == null ? null : m.getMethodType().withName("removeAttribute"));
                        }
                        if (MEMBER_GET_TYPED.matches(method) || CONFIG_GET_TYPED.matches(method)) {
                            String parser = PARSERS.get(name.substring("get".length(), name.length() - "Attribute".length()));
                            if (parser != null) {
                                String owner = MEMBER_GET_TYPED.matches(method) ? "com.hazelcast.cluster.Member" : MEMBER_ATTRIBUTE_CONFIG;
                                return JavaTemplate.builder(parser + ".valueOf(#{any(" + owner + ")}.getAttribute(#{any(String)}))")
                                        .javaParser(Hazelcast5Parser.parser(ctx))
                                        .build()
                                        .apply(getCursor(), m.getCoordinates().replace(), m.getSelect(), m.getArguments().get(0));
                            }
                        }
                        if (CONFIG_SET_TYPED.matches(method)) {
                            String type = name.substring("set".length(), name.length() - "Attribute".length());
                            if (PARSERS.containsKey(type)) {
                                return JavaTemplate.builder("#{any(" + MEMBER_ATTRIBUTE_CONFIG + ")}.setAttribute(#{any(String)}, String.valueOf(#{any()}))")
                                        .javaParser(Hazelcast5Parser.parser(ctx))
                                        .build()
                                        .apply(getCursor(), m.getCoordinates().replace(),
                                                m.getSelect(), m.getArguments().get(0), m.getArguments().get(1));
                            }
                        }
                        return m;
                    }
                });
    }
}
