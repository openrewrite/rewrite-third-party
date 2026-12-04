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

import org.jspecify.annotations.Nullable;
import org.openrewrite.Cursor;
import org.openrewrite.java.tree.Expression;
import org.openrewrite.java.tree.J;
import org.openrewrite.java.tree.JavaType;
import org.openrewrite.java.tree.Statement;

final class Invocations {

    private Invocations() {
    }

    /**
     * Whether the tree at the cursor is a statement of its own, so that its value is not used and it can be removed
     * or replaced by a call that returns something else.
     */
    static boolean isStatement(Cursor cursor) {
        Object parent = cursor.getParentTreeCursor().getValue();
        return parent instanceof J.Block ||
               parent instanceof J.Case ||
               parent instanceof J.If ||
               parent instanceof J.If.Else ||
               parent instanceof J.ForLoop ||
               parent instanceof J.ForEachLoop ||
               parent instanceof J.WhileLoop ||
               parent instanceof J.DoWhileLoop ||
               parent instanceof J.Label;
    }

    /**
     * The receiver of a call that is dropped from the middle of a chain, keeping the call's own leading whitespace.
     */
    static @Nullable Expression unwrap(J.MethodInvocation method) {
        Expression select = method.getSelect();
        return select == null ? null : select.withPrefix(method.getPrefix());
    }

    static boolean isCallTo(@Nullable Expression expression, String declaringType, String name) {
        if (!(expression instanceof J.MethodInvocation)) {
            return false;
        }
        JavaType.Method type = ((J.MethodInvocation) expression).getMethodType();
        return type != null &&
               type.getName().equals(name) &&
               type.getDeclaringType().getFullyQualifiedName().equals(declaringType);
    }

    static boolean isStatementExpression(Statement statement) {
        return statement instanceof J.MethodInvocation || statement instanceof J.Assignment;
    }
}
