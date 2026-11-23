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
import org.openrewrite.Cursor;
import org.openrewrite.ExecutionContext;
import org.openrewrite.Preconditions;
import org.openrewrite.Recipe;
import org.openrewrite.TreeVisitor;
import org.openrewrite.java.JavaTemplate;
import org.openrewrite.java.JavaVisitor;
import org.openrewrite.java.search.UsesType;
import org.openrewrite.java.tree.Expression;
import org.openrewrite.java.tree.J;
import org.openrewrite.java.tree.TypeUtils;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

public class MigrateICompletableFuture extends Recipe {

    private static final String I_COMPLETABLE_FUTURE = "com.hazelcast.core.ICompletableFuture";

    /**
     * The methods of {@code Future} that {@code CompletionStage} lacks, and its {@code toCompletableFuture()} has.
     */
    private static final Set<String> FUTURE_METHODS = new HashSet<>(Arrays.asList("get", "isDone", "isCancelled", "cancel"));

    @Getter
    final String displayName = "Use `CompletionStage` in place of `ICompletableFuture`";

    @Getter
    final String description = "Hazelcast 4.0 removed `ICompletableFuture`: the asynchronous methods of `IMap`, `Ringbuffer`, the CP data " +
            "structures and others return a `CompletionStage` instead. A `Future` method such as `get()` that is " +
            "called on one is called on its `toCompletableFuture()`. `andThen(ExecutionCallback)` is left for " +
            "`whenCompleteAsync` to be written by hand.";

    @Override
    public TreeVisitor<?, ExecutionContext> getVisitor() {
        return Preconditions.check(new UsesType<>(I_COMPLETABLE_FUTURE, false), new JavaVisitor<ExecutionContext>() {
            @Override
            public J visitMethodInvocation(J.MethodInvocation method, ExecutionContext ctx) {
                J j = super.visitMethodInvocation(method, ctx);
                if (!(j instanceof J.MethodInvocation)) {
                    return j;
                }
                J.MethodInvocation m = (J.MethodInvocation) j;
                Expression select = m.getSelect();
                if (select == null || !FUTURE_METHODS.contains(m.getSimpleName()) ||
                    !TypeUtils.isOfClassType(select.getType(), I_COMPLETABLE_FUTURE)) {
                    return m;
                }
                Expression completableFuture = JavaTemplate.apply("#{any()}.toCompletableFuture()",
                        new Cursor(getCursor(), select), select.getCoordinates().replace(), select);
                return m.withSelect(completableFuture);
            }
        });
    }
}
