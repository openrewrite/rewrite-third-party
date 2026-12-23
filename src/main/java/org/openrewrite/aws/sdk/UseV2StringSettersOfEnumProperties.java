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
package org.openrewrite.aws.sdk;

import lombok.Getter;
import org.jspecify.annotations.Nullable;
import org.openrewrite.ExecutionContext;
import org.openrewrite.Recipe;
import org.openrewrite.TreeVisitor;
import org.openrewrite.java.JavaIsoVisitor;
import org.openrewrite.java.search.UsesType;
import org.openrewrite.java.tree.J;
import org.openrewrite.java.tree.JavaType;
import org.openrewrite.java.tree.TypeUtils;

import java.util.List;

/**
 * v1 sets a list of enum values from strings through an overload of the same setter, where v2 names it
 * {@code xWithStrings}. v2-migration keeps the name, so {@code withAttributeNames(names)} would become an
 * {@code attributeNames(names)} that only takes enum values.
 */
public class UseV2StringSettersOfEnumProperties extends Recipe {

    @Getter
    final String displayName = "Use the string setters of AWS SDK v2 enum list properties";

    @Getter
    final String description = "Renames v1 model setters that take strings for a list of enum values, such as " +
           "`GetQueueAttributesRequest.withAttributeNames(List<String>)`, so that v2-migration turns them into v2's " +
           "`attributeNamesWithStrings` rather than `attributeNames`, which only takes enum values.";

    @Override
    public TreeVisitor<?, ExecutionContext> getVisitor() {
        return JavaOnly.check(new UsesType<>("com.amazonaws.services..model.*", false), new JavaIsoVisitor<ExecutionContext>() {
            @Override
            public J.MethodInvocation visitMethodInvocation(J.MethodInvocation method, ExecutionContext ctx) {
                J.MethodInvocation m = super.visitMethodInvocation(method, ctx);
                JavaType.Method type = m.getMethodType();
                String name = m.getSimpleName();
                if (type == null || !(name.startsWith("with") || name.startsWith("set")) ||
                       !type.getDeclaringType().getFullyQualifiedName().startsWith("com.amazonaws.services.") ||
                       !type.getDeclaringType().getPackageName().endsWith(".model") ||
                       !takesStrings(m) || !hasEnumOverload(type.getDeclaringType(), name)) {
                    return m;
                }
                JavaType.Method renamed = type.withName(name + "WithStrings");
                return m.withName(m.getName().withSimpleName(renamed.getName()).withType(renamed)).withMethodType(renamed);
            }
        });
    }

    // decided on the arguments, as the overload expansion types its calls with whichever overload it found first
    private static boolean takesStrings(J.MethodInvocation m) {
        if (m.getArguments().size() == 1 && isStrings(m.getArguments().get(0).getType())) {
            return true;
        }
        return !m.getArguments().isEmpty() && !(m.getArguments().get(0) instanceof J.Empty) &&
               m.getArguments().stream().allMatch(a -> TypeUtils.isString(a.getType()));
    }

    private static boolean isStrings(@Nullable JavaType parameter) {
        if (parameter instanceof JavaType.Array) {
            return TypeUtils.isString(((JavaType.Array) parameter).getElemType());
        }
        if (parameter instanceof JavaType.Parameterized && TypeUtils.isAssignableTo("java.util.Collection", parameter)) {
            List<JavaType> typeParameters = ((JavaType.Parameterized) parameter).getTypeParameters();
            return typeParameters.size() == 1 && TypeUtils.isString(typeParameters.get(0));
        }
        return false;
    }

    private static boolean hasEnumOverload(JavaType.FullyQualified declaring, String name) {
        for (JavaType.Method overload : declaring.getMethods()) {
            if (overload.getName().equals(name) && overload.getParameterTypes().size() == 1 &&
                   isEnum(overload.getParameterTypes().get(0))) {
                return true;
            }
        }
        return false;
    }

    private static boolean isEnum(JavaType parameter) {
        JavaType element = parameter instanceof JavaType.Array ? ((JavaType.Array) parameter).getElemType() :
               parameter instanceof JavaType.Parameterized && ((JavaType.Parameterized) parameter).getTypeParameters().size() == 1 ?
                      ((JavaType.Parameterized) parameter).getTypeParameters().get(0) : null;
        JavaType.FullyQualified fq = TypeUtils.asFullyQualified(element);
        return fq != null && fq.getKind() == JavaType.FullyQualified.Kind.Enum;
    }
}
