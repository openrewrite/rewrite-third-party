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
import org.openrewrite.java.JavaTemplate;
import org.openrewrite.java.MethodMatcher;
import org.openrewrite.java.search.UsesMethod;
import org.openrewrite.java.tree.Expression;
import org.openrewrite.java.tree.J;
import org.openrewrite.java.tree.Space;

public class MigrateCPDataStructures extends Recipe {

    private static final MethodMatcher CP_GETTERS = new MethodMatcher(
            "com.hazelcast.core.HazelcastInstance get*(String)");

    @Getter
    final String displayName = "Get Hazelcast locks, atomics, latches and semaphores from the CP Subsystem";

    @Getter
    final String description = "Hazelcast 4.0 removed `HazelcastInstance.getLock(..)`, `getAtomicLong(..)`, `getAtomicReference(..)`, " +
            "`getCountDownLatch(..)` and `getSemaphore(..)`. These data structures are now obtained from " +
            "`HazelcastInstance.getCPSubsystem()`, and `ILock` became `FencedLock`. A cluster without CP members " +
            "runs them in the CP Subsystem's unsafe mode, which keeps the consistency guarantees of Hazelcast 3.";

    @Override
    public TreeVisitor<?, ExecutionContext> getVisitor() {
        return Preconditions.check(new UsesMethod<>(CP_GETTERS), new JavaIsoVisitor<ExecutionContext>() {
            @Override
            public J.MethodInvocation visitMethodInvocation(J.MethodInvocation method, ExecutionContext ctx) {
                J.MethodInvocation m = super.visitMethodInvocation(method, ctx);
                if (!CP_GETTERS.matches(m)) {
                    return m;
                }
                String name = m.getSimpleName();
                if (!"getLock".equals(name) && !"getAtomicLong".equals(name) && !"getAtomicReference".equals(name) &&
                    !"getCountDownLatch".equals(name) && !"getSemaphore".equals(name)) {
                    return m;
                }
                Expression select = m.getSelect();
                if (select == null) {
                    return m;
                }
                return JavaTemplate.builder("#{any(com.hazelcast.core.HazelcastInstance)}.getCPSubsystem()." + name + "(#{any(java.lang.String)})")
                        .javaParser(Hazelcast5Parser.parser(ctx))
                        .build()
                        .apply(getCursor(), m.getCoordinates().replace(), select.withPrefix(Space.EMPTY), m.getArguments().get(0));
            }
        });
    }
}
