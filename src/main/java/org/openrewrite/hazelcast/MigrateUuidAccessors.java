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
import org.openrewrite.java.tree.TypeUtils;

public class MigrateUuidAccessors extends Recipe {

    private static final MethodMatcher ENDPOINT_GET_UUID = new MethodMatcher("com.hazelcast.core.Endpoint getUuid()", true);
    private static final MethodMatcher GET_TXN_ID = new MethodMatcher("com.hazelcast.transaction.TransactionContext getTxnId()", true);
    private static final MethodMatcher TO_STRING = new MethodMatcher("java.lang.Object toString()", true);

    @Getter
    final String displayName = "Keep `String` UUIDs of Hazelcast members, clients and transactions";

    @Getter
    final String description = "Hazelcast 4.0 changed `getUuid()` of `Member`, `Client` and `Endpoint`, and `TransactionContext.getTxnId()`, " +
            "to return a `UUID` instead of a `String`. Where the value is used, this appends `.toString()`, so that " +
            "the code goes on comparing, storing and passing the same `String` it did before, rather than a `UUID` " +
            "that `equals` no `String`. String concatenation, which converts the value itself, is left alone.";

    @Override
    public TreeVisitor<?, ExecutionContext> getVisitor() {
        return Preconditions.check(Preconditions.or(new UsesMethod<>(ENDPOINT_GET_UUID), new UsesMethod<>(GET_TXN_ID)),
                new JavaVisitor<ExecutionContext>() {
                    @Override
                    public J visitMethodInvocation(J.MethodInvocation method, ExecutionContext ctx) {
                        J j = super.visitMethodInvocation(method, ctx);
                        if (!(j instanceof J.MethodInvocation) ||
                            !ENDPOINT_GET_UUID.matches(method) && !GET_TXN_ID.matches(method) ||
                            !TypeUtils.isString(method.getType()) ||
                            Invocations.isStatement(getCursor()) ||
                            convertedAnyway()) {
                            return j;
                        }
                        return JavaTemplate.apply("#{any()}.toString()", getCursor(), method.getCoordinates().replace(), j);
                    }

                    /**
                     * Whether the value becomes a {@code String} without help: it is the receiver of {@code toString()},
                     * or an operand of a string concatenation.
                     */
                    private boolean convertedAnyway() {
                        Object parent = getCursor().getParentTreeCursor().getValue();
                        if (parent instanceof J.MethodInvocation) {
                            J.MethodInvocation call = (J.MethodInvocation) parent;
                            return call.getSelect() == getCursor().getValue() && TO_STRING.matches(call);
                        }
                        if (parent instanceof J.Binary) {
                            J.Binary binary = (J.Binary) parent;
                            return binary.getOperator() == J.Binary.Type.Addition && TypeUtils.isString(binary.getType());
                        }
                        return false;
                    }
                });
    }
}
