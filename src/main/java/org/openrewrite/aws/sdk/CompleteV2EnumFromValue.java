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
import org.openrewrite.java.tree.Expression;
import org.openrewrite.java.tree.J;
import org.openrewrite.java.tree.JavaType;
import org.openrewrite.java.tree.TypeUtils;

public class CompleteV2EnumFromValue extends Recipe {

    @Getter
    final String displayName = "Drop `fromValue` around AWS SDK v2 getters that return the enum";

    @Getter
    final String description = "In SDK v1 a model's getter for an enum-valued member returns a `String`, so code reads it " +
            "with `TimeToLiveStatus.fromValue(description.getTimeToLiveStatus())`. Runs after " +
            "`software.amazon.awssdk.v2migration.AwsSdkJavaV1ToV2`, which renames the getter to v2's `timeToLiveStatus()`. " +
            "That returns the enum itself, so `fromValue` around it does not compile and is dropped.";

    @Override
    public TreeVisitor<?, ExecutionContext> getVisitor() {
        return JavaOnly.check(new UsesType<>("software.amazon.awssdk.services..*", false), new JavaIsoVisitor<ExecutionContext>() {
            @Override
            public J.MethodInvocation visitMethodInvocation(J.MethodInvocation method, ExecutionContext ctx) {
                J.MethodInvocation m = super.visitMethodInvocation(method, ctx);
                if (!"fromValue".equals(m.getSimpleName()) || m.getSelect() == null || m.getArguments().size() != 1 ||
                    !(m.getArguments().get(0) instanceof J.MethodInvocation)) {
                    return m;
                }
                JavaType.FullyQualified enumType = TypeUtils.asFullyQualified(m.getSelect().getType());
                if (enumType == null || !isV2Model(enumType.getFullyQualifiedName())) {
                    return m;
                }
                J.MethodInvocation getter = (J.MethodInvocation) m.getArguments().get(0);
                if (returnsEnum(getter, enumType)) {
                    return getter.withPrefix(m.getPrefix());
                }
                return m;
            }
        });
    }

    /**
     * Whether the argument is a v2 model's fluent getter of the enum: it returns the enum, or, where AWS's renaming left
     * its type behind, a getter on a v2 model is named for the enum, as v2 names the enum of a member after the member.
     */
    private static boolean returnsEnum(J.MethodInvocation getter, JavaType.FullyQualified enumType) {
        if (getter.getArguments().stream().anyMatch(a -> !(a instanceof J.Empty))) {
            return false;
        }
        if (getter.getMethodType() != null && TypeUtils.isOfClassType(getter.getMethodType().getReturnType(), enumType.getFullyQualifiedName())) {
            return true;
        }
        Expression select = getter.getSelect();
        JavaType.FullyQualified model = select == null ? null : TypeUtils.asFullyQualified(select.getType());
        String name = getter.getSimpleName();
        return model != null && isV2Model(model.getFullyQualifiedName()) && !name.isEmpty() &&
               (Character.toUpperCase(name.charAt(0)) + name.substring(1)).equals(enumType.getClassName());
    }

    private static boolean isV2Model(@Nullable String fqn) {
        return fqn != null && fqn.startsWith("software.amazon.awssdk.services.") && fqn.contains(".model.");
    }
}
