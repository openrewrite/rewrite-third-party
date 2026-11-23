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
import org.openrewrite.java.JavaIsoVisitor;
import org.openrewrite.java.tree.J;
import org.openrewrite.java.tree.JavaType;
import org.openrewrite.java.tree.Statement;
import org.openrewrite.java.tree.TypeUtils;
import org.openrewrite.java.search.UsesType;

public class RemoveMemberAttributeChanged extends Recipe {

    private static final String MEMBER_ATTRIBUTE_EVENT = "com.hazelcast.core.MemberAttributeEvent";

    @Getter
    final String displayName = "Remove `MembershipListener.memberAttributeChanged`";

    @Getter
    final String description = "Hazelcast 4.0 made member attributes immutable, and removed `MembershipListener.memberAttributeChanged` " +
            "and `MemberAttributeEvent` with them. This removes the method from the listeners that implement it.";

    @Override
    public TreeVisitor<?, ExecutionContext> getVisitor() {
        return Preconditions.check(new UsesType<>(MEMBER_ATTRIBUTE_EVENT, false), new JavaIsoVisitor<ExecutionContext>() {
            @Override
            public J.Block visitBlock(J.Block block, ExecutionContext ctx) {
                J.Block b = super.visitBlock(block, ctx);
                J.Block result = b.withStatements(org.openrewrite.internal.ListUtils.map(b.getStatements(), statement -> {
                    if (isMemberAttributeChanged(statement)) {
                        maybeRemoveImport(MEMBER_ATTRIBUTE_EVENT);
                        return null;
                    }
                    return statement;
                }));
                return result;
            }
        });
    }

    private static boolean isMemberAttributeChanged(Statement statement) {
        if (!(statement instanceof J.MethodDeclaration)) {
            return false;
        }
        J.MethodDeclaration method = (J.MethodDeclaration) statement;
        if (!"memberAttributeChanged".equals(method.getSimpleName()) || method.getParameters().size() != 1 ||
            !(method.getParameters().get(0) instanceof J.VariableDeclarations)) {
            return false;
        }
        JavaType parameterType = ((J.VariableDeclarations) method.getParameters().get(0)).getType();
        return TypeUtils.isOfClassType(parameterType, MEMBER_ATTRIBUTE_EVENT);
    }
}
