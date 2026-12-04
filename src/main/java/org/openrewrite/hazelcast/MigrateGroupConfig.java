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
import org.openrewrite.java.JavaIsoVisitor;
import org.openrewrite.java.JavaTemplate;
import org.openrewrite.java.JavaVisitor;
import org.openrewrite.java.MethodMatcher;
import org.openrewrite.java.search.UsesMethod;
import org.openrewrite.java.search.UsesType;
import org.openrewrite.java.tree.*;
import org.openrewrite.marker.Markers;

import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

import static java.util.Collections.emptyList;

public class MigrateGroupConfig extends Recipe {

    private static final String GROUP_CONFIG = "com.hazelcast.config.GroupConfig";
    private static final String VARIABLES = "GROUP_CONFIG_VARIABLES";

    private static final MethodMatcher GET_GROUP_CONFIG = new MethodMatcher("com.hazelcast..* getGroupConfig()");
    private static final MethodMatcher SET_GROUP_CONFIG = new MethodMatcher("com.hazelcast..* setGroupConfig(" + GROUP_CONFIG + ")");
    private static final MethodMatcher SET_NAME = new MethodMatcher(GROUP_CONFIG + " setName(String)");
    private static final MethodMatcher GET_NAME = new MethodMatcher(GROUP_CONFIG + " getName()");
    private static final MethodMatcher SET_PASSWORD = new MethodMatcher(GROUP_CONFIG + " setPassword(String)");
    private static final MethodMatcher NEW_GROUP_CONFIG = new MethodMatcher(GROUP_CONFIG + " <constructor>(..)");

    @Getter
    final String displayName = "Replace Hazelcast `GroupConfig` with the cluster name";

    @Getter
    final String description = "Hazelcast 4.0 removed `GroupConfig`. The group name became the cluster name, which " +
            "`Config.setClusterName(String)` and `ClientConfig.setClusterName(String)` set, and the group password " +
            "was removed without a replacement, so setting it is dropped. A local `GroupConfig` variable becomes the " +
            "cluster name it held, or, when it was the configuration's own `GroupConfig`, calls on that configuration.";

    @Override
    public TreeVisitor<?, ExecutionContext> getVisitor() {
        return Preconditions.check(
                Preconditions.or(new UsesType<>(GROUP_CONFIG, false), new UsesMethod<>(GET_GROUP_CONFIG)),
                new JavaVisitor<ExecutionContext>() {
                    @Override
                    public J visitCompilationUnit(J.CompilationUnit cu, ExecutionContext ctx) {
                        J c = super.visitCompilationUnit(cu, ctx);
                        if (c != cu) {
                            maybeRemoveImport(GROUP_CONFIG);
                        }
                        return c;
                    }


                    @Override
                    public J visitBlock(J.Block block, ExecutionContext ctx) {
                        Map<String, GroupVariable> variables = new HashMap<>();
                        for (Statement statement : block.getStatements()) {
                            if (!(statement instanceof J.VariableDeclarations)) {
                                continue;
                            }
                            J.VariableDeclarations declarations = (J.VariableDeclarations) statement;
                            if (declarations.getVariables().size() != 1 ||
                                !TypeUtils.isOfClassType(declarations.getType(), GROUP_CONFIG)) {
                                continue;
                            }
                            J.VariableDeclarations.NamedVariable variable = declarations.getVariables().get(0);
                            Expression initializer = variable.getInitializer();
                            if (initializer instanceof J.MethodInvocation &&
                                GET_GROUP_CONFIG.matches((J.MethodInvocation) initializer) &&
                                ((J.MethodInvocation) initializer).getSelect() instanceof J.Identifier) {
                                J.MethodInvocation getGroupConfig = (J.MethodInvocation) initializer;
                                variables.put(variable.getSimpleName(), new GroupVariable(
                                        (J.Identifier) getGroupConfig.getSelect(), declaringType(getGroupConfig), null));
                            } else if (initializer != null && builtName(initializer) != null) {
                                String name = isNameFree(block, "clusterName") ? "clusterName" : variable.getSimpleName();
                                variables.put(variable.getSimpleName(), new GroupVariable(null, null, name));
                            }
                        }
                        if (!variables.isEmpty()) {
                            getCursor().putMessage(VARIABLES, variables);
                        }
                        return super.visitBlock(block, ctx);
                    }

                    @Override
                    public @Nullable J visitVariableDeclarations(J.VariableDeclarations multiVariable, ExecutionContext ctx) {
                        if (multiVariable.getVariables().size() == 1) {
                            J.VariableDeclarations.NamedVariable variable = multiVariable.getVariables().get(0);
                            GroupVariable groupVariable = lookup(variable.getSimpleName());
                            if (groupVariable != null && TypeUtils.isOfClassType(multiVariable.getType(), GROUP_CONFIG)) {
                                if (groupVariable.isAlias()) {
                                    return null;
                                }
                                Expression initializer = variable.getInitializer();
                                BuiltName built = initializer == null ? null : builtName(initializer);
                                if (built != null) {
                                    if (built.name == null) {
                                        return JavaTemplate.builder("String " + groupVariable.valueName + " = \"dev\";")
                                                .contextSensitive()
                                                .build()
                                                .apply(getCursor(), multiVariable.getCoordinates().replace());
                                    }
                                    return JavaTemplate.builder("String " + groupVariable.valueName + " = #{any(java.lang.String)};")
                                            .contextSensitive()
                                            .build()
                                            .apply(getCursor(), multiVariable.getCoordinates().replace(), built.name);
                                }
                            }
                        }
                        return super.visitVariableDeclarations(multiVariable, ctx);
                    }

                    @Override
                    public @Nullable J visitMethodInvocation(J.MethodInvocation method, ExecutionContext ctx) {
                        J j = super.visitMethodInvocation(method, ctx);
                        if (!(j instanceof J.MethodInvocation)) {
                            return j;
                        }
                        J.MethodInvocation m = (J.MethodInvocation) j;
                        Expression select = m.getSelect();
                        GroupVariable variable = select instanceof J.Identifier ?
                                lookup(((J.Identifier) select).getSimpleName()) : null;

                        if (SET_NAME.matches(m)) {
                            if (GET_GROUP_CONFIG.matches(select)) {
                                J.MethodInvocation getGroupConfig = (J.MethodInvocation) select;
                                return setClusterName(m, getGroupConfig.getSelect(), declaringType(getGroupConfig),
                                        m.getArguments().get(0), ctx);
                            }
                            if (variable != null && Invocations.isStatement(getCursor())) {
                                if (variable.isAlias()) {
                                    return setClusterName(m, variable.owner, variable.ownerType, m.getArguments().get(0), ctx);
                                }
                                return JavaTemplate.builder(variable.valueName + " = #{any(java.lang.String)}")
                                        .contextSensitive()
                                        .build()
                                        .apply(updateCursor(m), m.getCoordinates().replace(), m.getArguments().get(0));
                            }
                        } else if (GET_NAME.matches(m)) {
                            if (GET_GROUP_CONFIG.matches(select)) {
                                J.MethodInvocation getGroupConfig = (J.MethodInvocation) select;
                                return getClusterName(m, getGroupConfig.getSelect(), declaringType(getGroupConfig), ctx);
                            }
                            if (variable != null) {
                                return variable.isAlias() ?
                                        getClusterName(m, variable.owner, variable.ownerType, ctx) :
                                        valueIdentifier(variable.valueName, m.getPrefix());
                            }
                        } else if (SET_PASSWORD.matches(m)) {
                            if (GET_GROUP_CONFIG.matches(select) || variable != null) {
                                if (getCursor().getParentTreeCursor().getValue() instanceof J.Block) {
                                    return null;
                                }
                            } else if (select != null && !TypeUtils.isOfClassType(select.getType(), GROUP_CONFIG)) {
                                // The receiver became a configuration's `setClusterName(..)` call
                                return Invocations.unwrap(m);
                            }
                        } else if (SET_GROUP_CONFIG.matches(m) && select != null) {
                            Expression argument = m.getArguments().get(0);
                            String ownerType = declaringType(m);
                            BuiltName built = builtName(argument);
                            if (built != null) {
                                if (built.name != null) {
                                    return setClusterName(m, select, ownerType, built.name, ctx);
                                }
                                return removeOrUnwrap(m);
                            }
                            if (argument instanceof J.Identifier) {
                                GroupVariable argumentVariable = lookup(((J.Identifier) argument).getSimpleName());
                                if (argumentVariable != null) {
                                    if (!argumentVariable.isAlias()) {
                                        return setClusterName(m, select, ownerType,
                                                valueIdentifier(argumentVariable.valueName, argument.getPrefix()), ctx);
                                    }
                                    if (select instanceof J.Identifier && argumentVariable.owner != null &&
                                        ((J.Identifier) select).getSimpleName().equals(argumentVariable.owner.getSimpleName())) {
                                        return removeOrUnwrap(m);
                                    }
                                    J.MethodInvocation clusterName = getClusterName(m, argumentVariable.owner,
                                            argumentVariable.ownerType, ctx);
                                    return setClusterName(m, select, ownerType, clusterName, ctx);
                                }
                            }
                        }
                        return m;
                    }

                    private @Nullable J removeOrUnwrap(J.MethodInvocation m) {
                        if (getCursor().getParentTreeCursor().getValue() instanceof J.Block) {
                            return null;
                        }
                        return Invocations.unwrap(m);
                    }

                    private J.MethodInvocation setClusterName(J.MethodInvocation m, @Nullable Expression owner,
                                                              @Nullable String ownerType, Expression name, ExecutionContext ctx) {
                        if (owner == null || ownerType == null) {
                            return m;
                        }
                        return JavaTemplate.builder("#{any(" + ownerType + ")}.setClusterName(#{any(java.lang.String)})")
                                .javaParser(Hazelcast5Parser.parser(ctx))
                                .build()
                                .apply(updateCursor(m), m.getCoordinates().replace(), owner.withPrefix(Space.EMPTY), name);
                    }

                    private J.MethodInvocation getClusterName(J.MethodInvocation m, @Nullable Expression owner,
                                                              @Nullable String ownerType, ExecutionContext ctx) {
                        if (owner == null || ownerType == null) {
                            return m;
                        }
                        return JavaTemplate.builder("#{any(" + ownerType + ")}.getClusterName()")
                                .javaParser(Hazelcast5Parser.parser(ctx))
                                .build()
                                .apply(updateCursor(m), m.getCoordinates().replace(), owner.withPrefix(Space.EMPTY));
                    }

                    private @Nullable GroupVariable lookup(String name) {
                        Iterator<Cursor> cursors = getCursor().getPathAsCursors();
                        while (cursors.hasNext()) {
                            Map<String, GroupVariable> variables = cursors.next().getMessage(VARIABLES);
                            if (variables != null && variables.containsKey(name)) {
                                return variables.get(name);
                            }
                        }
                        return null;
                    }
                });
    }

    private static @Nullable String declaringType(J.MethodInvocation method) {
        JavaType.Method type = method.getMethodType();
        return type == null ? null : type.getDeclaringType().getFullyQualifiedName();
    }

    private static J.Identifier valueIdentifier(String name, Space prefix) {
        JavaType string = JavaType.ShallowClass.build("java.lang.String");
        return new J.Identifier(Tree.randomId(), prefix, Markers.EMPTY, emptyList(), name, string,
                new JavaType.Variable(null, 0, name, null, string, emptyList()));
    }

    private static boolean isNameFree(J.Block block, String name) {
        AtomicBoolean used = new AtomicBoolean();
        new JavaIsoVisitor<AtomicBoolean>() {
            @Override
            public J.Identifier visitIdentifier(J.Identifier identifier, AtomicBoolean found) {
                if (name.equals(identifier.getSimpleName())) {
                    found.set(true);
                }
                return identifier;
            }
        }.visit(block, used);
        return !used.get();
    }

    /**
     * The name a `GroupConfig` built in place carries, as in `new GroupConfig("name", "password")` or
     * `new GroupConfig().setName("name")`, or null when the expression does not build one.
     */
    private static @Nullable BuiltName builtName(Expression expression) {
        if (expression instanceof J.NewClass && NEW_GROUP_CONFIG.matches(expression)) {
            J.NewClass newClass = (J.NewClass) expression;
            Expression first = newClass.getArguments().isEmpty() ? null : newClass.getArguments().get(0);
            return new BuiltName(first == null || first instanceof J.Empty ? null : first);
        }
        if (expression instanceof J.MethodInvocation) {
            J.MethodInvocation method = (J.MethodInvocation) expression;
            if ((SET_NAME.matches(method) || SET_PASSWORD.matches(method)) && method.getSelect() != null) {
                BuiltName inner = builtName(method.getSelect());
                if (inner != null && SET_NAME.matches(method)) {
                    return new BuiltName(method.getArguments().get(0));
                }
                return inner;
            }
        }
        return null;
    }

    private static final class BuiltName {
        final @Nullable Expression name;

        BuiltName(@Nullable Expression name) {
            this.name = name;
        }
    }

    private static final class GroupVariable {
        /**
         * The configuration whose `GroupConfig` the variable holds, for `GroupConfig g = config.getGroupConfig()`.
         */
        final J.@Nullable Identifier owner;
        final @Nullable String ownerType;
        /**
         * The name of the `String` variable a `GroupConfig` built in place becomes.
         */
        final @Nullable String valueName;

        GroupVariable(J.@Nullable Identifier owner, @Nullable String ownerType, @Nullable String valueName) {
            this.owner = owner;
            this.ownerType = ownerType;
            this.valueName = valueName;
        }

        boolean isAlias() {
            return owner != null;
        }
    }
}
