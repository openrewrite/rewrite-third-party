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
import org.openrewrite.java.JavaIsoVisitor;
import org.openrewrite.java.JavaTemplate;
import org.openrewrite.java.JavaVisitor;
import org.openrewrite.java.MethodMatcher;
import org.openrewrite.java.search.UsesType;
import org.openrewrite.java.tree.*;

import java.util.HashSet;
import java.util.Set;

public class MigrateListenerRegistrationIds extends Recipe {

    private static final MethodMatcher THEN_RETURN = new MethodMatcher("org.mockito.stubbing.OngoingStubbing thenReturn(..)");
    private static final MethodMatcher WHEN = new MethodMatcher("org.mockito.Mockito when(..)");

    @Getter
    final String displayName = "Use `UUID` for Hazelcast listener registration IDs";

    @Getter
    final String description = "Hazelcast 4.0 changed the registration ID that methods such as `ITopic.addMessageListener` and " +
            "`IMap.addEntryListener` return, and that the matching `remove...Listener` methods take, from " +
            "`String` to `UUID`. A `String` field or local variable that holds only registration IDs becomes a " +
            "`UUID`. Elsewhere a registration ID that is used as a `String` gets `.toString()`, and a `String` " +
            "passed to a `remove...Listener` method gets `UUID.fromString(..)`.";

    @Override
    public TreeVisitor<?, ExecutionContext> getVisitor() {
        return Preconditions.check(new UsesType<>("com.hazelcast..*", false), new JavaVisitor<ExecutionContext>() {

            @Override
            public J visitCompilationUnit(J.CompilationUnit cu, ExecutionContext ctx) {
                Set<JavaType.Variable> registrations = registrationVariables(cu);
                getCursor().putMessage("registrations", registrations);
                J.CompilationUnit c = (J.CompilationUnit) super.visitCompilationUnit(cu, ctx);
                if (c != cu && !registrations.isEmpty()) {
                    maybeAddImport(Uuids.UUID);
                }
                return c;
            }

            @Override
            public J visitVariableDeclarations(J.VariableDeclarations multiVariable, ExecutionContext ctx) {
                J.VariableDeclarations v = (J.VariableDeclarations) super.visitVariableDeclarations(multiVariable, ctx);
                if (TypeUtils.isString(v.getType()) && !v.getVariables().isEmpty()) {
                    Set<JavaType.Variable> registrations = registrations();
                    // The variables as they were before their names were given the UUID type
                    for (J.VariableDeclarations.NamedVariable variable : multiVariable.getVariables()) {
                        if (variable.getVariableType() == null || !registrations.contains(variable.getVariableType())) {
                            return v;
                        }
                    }
                    maybeAddImport(Uuids.UUID);
                    return Uuids.declaredAsUuid(v);
                }
                return v;
            }

            @Override
            public J visitIdentifier(J.Identifier ident, ExecutionContext ctx) {
                J.Identifier i = (J.Identifier) super.visitIdentifier(ident, ctx);
                if (i.getFieldType() != null && TypeUtils.isString(i.getFieldType().getType()) &&
                    registrations().contains(i.getFieldType())) {
                    JavaType.FullyQualified uuid = Uuids.type();
                    return i.withType(uuid).withFieldType(i.getFieldType().withType(uuid));
                }
                return i;
            }

            @Override
            public J visitMethodInvocation(J.MethodInvocation method, ExecutionContext ctx) {
                J.MethodInvocation original = method;
                J j = super.visitMethodInvocation(method, ctx);
                if (!(j instanceof J.MethodInvocation)) {
                    return j;
                }
                J.MethodInvocation m = (J.MethodInvocation) j;
                if (isRemove(original)) {
                    Expression id = original.getArguments().get(0);
                    if (TypeUtils.isString(id.getType()) && !isRegistration(id) && !isAdd(id)) {
                        return fromString(m, ctx);
                    }
                } else if (isAdd(original) && usedAsString(getCursor())) {
                    maybeAddImport(Uuids.UUID);
                    return JavaTemplate.apply("#{any()}.toString()", getCursor(), m.getCoordinates().replace(), m);
                } else if (THEN_RETURN.matches(original) && original.getSelect() instanceof J.MethodInvocation &&
                           WHEN.matches(original.getSelect()) &&
                           isAdd(((J.MethodInvocation) original.getSelect()).getArguments().get(0)) &&
                           original.getArguments().size() == 1 && TypeUtils.isString(original.getArguments().get(0).getType())) {
                    return fromString(m, ctx);
                }
                return m;
            }

            private J.MethodInvocation fromString(J.MethodInvocation m, ExecutionContext ctx) {
                maybeAddImport(Uuids.UUID);
                Expression id = m.getArguments().get(0);
                J.MethodInvocation wrapped = JavaTemplate.builder("UUID.fromString(#{any(java.lang.String)})")
                        .imports(Uuids.UUID)
                        .build()
                        .apply(new Cursor(getCursor(), id), id.getCoordinates().replace(), id);
                return m.withArguments(java.util.Collections.singletonList(wrapped.withPrefix(id.getPrefix())));
            }

            private boolean isRegistration(Expression expression) {
                JavaType.Variable variable = null;
                if (expression instanceof J.Identifier) {
                    variable = ((J.Identifier) expression).getFieldType();
                } else if (expression instanceof J.FieldAccess) {
                    variable = ((J.FieldAccess) expression).getName().getFieldType();
                }
                return variable != null && registrations().contains(variable);
            }

            @SuppressWarnings("unchecked")
            private Set<JavaType.Variable> registrations() {
                Set<JavaType.Variable> registrations = getCursor().getNearestMessage("registrations");
                return registrations == null ? new HashSet<>() : registrations;
            }

            /**
             * Whether the value of the registration call at the cursor goes where only a {@code String} will do: into a
             * {@code String} that does not become a {@code UUID}, or out of a method that returns a {@code String}.
             */
            private boolean usedAsString(Cursor cursor) {
                Object parent = cursor.getParentTreeCursor().getValue();
                if (parent instanceof J.Assignment) {
                    J.Assignment assignment = (J.Assignment) parent;
                    return TypeUtils.isString(assignment.getVariable().getType()) && !isRegistration(assignment.getVariable());
                }
                if (parent instanceof J.VariableDeclarations.NamedVariable) {
                    J.VariableDeclarations.NamedVariable variable = (J.VariableDeclarations.NamedVariable) parent;
                    return TypeUtils.isString(variable.getType()) &&
                           (variable.getVariableType() == null || !registrations().contains(variable.getVariableType()));
                }
                if (parent instanceof J.Return) {
                    J.MethodDeclaration enclosing = cursor.firstEnclosing(J.MethodDeclaration.class);
                    return enclosing != null && enclosing.getReturnTypeExpression() != null &&
                           TypeUtils.isString(enclosing.getReturnTypeExpression().getType());
                }
                return false;
            }
        });
    }

    /**
     * The {@code String} fields and local variables of the compilation unit that hold only registration IDs: each is
     * assigned a registration call's value or passed to a {@code remove...Listener} method, and assigned nothing but a
     * registration call's value or {@code null}. Method parameters are not among them, since their callers decide
     * what they hold.
     */
    private static Set<JavaType.Variable> registrationVariables(J.CompilationUnit cu) {
        Set<JavaType.Variable> candidates = new HashSet<>();
        Set<JavaType.Variable> excluded = new HashSet<>();
        new JavaIsoVisitor<Integer>() {
            @Override
            public J.VariableDeclarations.NamedVariable visitVariable(J.VariableDeclarations.NamedVariable variable, Integer p) {
                J.VariableDeclarations.NamedVariable v = super.visitVariable(variable, p);
                JavaType.Variable type = v.getVariableType();
                if (type == null || !TypeUtils.isString(type.getType())) {
                    return v;
                }
                // Only fields and local variables declared as statements of their own, not parameters, resources
                // or loop variables, whose values come from elsewhere
                if (!(getCursor().getParentTreeCursor().getParentTreeCursor().getValue() instanceof J.Block)) {
                    excluded.add(type);
                } else if (v.getInitializer() != null) {
                    assigned(type, v.getInitializer());
                }
                return v;
            }

            @Override
            public J.Assignment visitAssignment(J.Assignment assignment, Integer p) {
                J.Assignment a = super.visitAssignment(assignment, p);
                JavaType.Variable type = variable(a.getVariable());
                if (type != null && TypeUtils.isString(type.getType())) {
                    assigned(type, a.getAssignment());
                }
                return a;
            }

            @Override
            public J.MethodInvocation visitMethodInvocation(J.MethodInvocation method, Integer p) {
                J.MethodInvocation m = super.visitMethodInvocation(method, p);
                if (isRemove(m)) {
                    JavaType.Variable type = variable(m.getArguments().get(0));
                    if (type != null && TypeUtils.isString(type.getType())) {
                        candidates.add(type);
                    }
                }
                return m;
            }

            private void assigned(JavaType.Variable variable, Expression value) {
                Expression unwrapped = value.unwrap();
                if (isAdd(unwrapped)) {
                    candidates.add(variable);
                } else if (!(unwrapped instanceof J.Literal && ((J.Literal) unwrapped).getValue() == null)) {
                    excluded.add(variable);
                }
            }
        }.visit(cu, 0);
        candidates.removeAll(excluded);
        return candidates;
    }

    private static JavaType.@Nullable Variable variable(Expression expression) {
        if (expression instanceof J.Identifier) {
            return ((J.Identifier) expression).getFieldType();
        }
        if (expression instanceof J.FieldAccess) {
            return ((J.FieldAccess) expression).getName().getFieldType();
        }
        return null;
    }

    /**
     * A Hazelcast 3 {@code add...Listener} method that returns a {@code String} registration ID.
     */
    static boolean isAdd(@Nullable Expression expression) {
        if (!(expression instanceof J.MethodInvocation)) {
            return false;
        }
        JavaType.Method type = ((J.MethodInvocation) expression).getMethodType();
        return type != null &&
               type.getName().startsWith("add") && type.getName().endsWith("Listener") &&
               TypeUtils.isString(type.getReturnType()) &&
               isHazelcast(type);
    }

    /**
     * A Hazelcast 3 {@code remove...Listener} method that takes a {@code String} registration ID.
     */
    static boolean isRemove(J.MethodInvocation method) {
        JavaType.Method type = method.getMethodType();
        return type != null &&
               type.getName().startsWith("remove") && type.getName().endsWith("Listener") &&
               type.getParameterTypes().size() == 1 && TypeUtils.isString(type.getParameterTypes().get(0)) &&
               method.getArguments().size() == 1 &&
               isHazelcast(type);
    }

    private static boolean isHazelcast(JavaType.Method type) {
        return type.getDeclaringType().getFullyQualifiedName().startsWith("com.hazelcast.");
    }
}
