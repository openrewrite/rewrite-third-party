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
import org.openrewrite.ExecutionContext;
import org.openrewrite.Preconditions;
import org.openrewrite.Recipe;
import org.openrewrite.TreeVisitor;
import org.openrewrite.java.JavaTemplate;
import org.openrewrite.java.JavaVisitor;
import org.openrewrite.java.MethodMatcher;
import org.openrewrite.java.search.UsesType;
import org.openrewrite.java.tree.J;

public class RemoveManagementCenterUrl extends Recipe {

    private static final String MANAGEMENT_CENTER_CONFIG = "com.hazelcast.config.ManagementCenterConfig";
    private static final MethodMatcher REMOVED_SETTERS = new MethodMatcher(MANAGEMENT_CENTER_CONFIG + " set*(..)");
    private static final MethodMatcher NEW_WITH_URL = new MethodMatcher(MANAGEMENT_CENTER_CONFIG + " <constructor>(String, int)");

    @Getter
    final String displayName = "Remove the Hazelcast Management Center URL from member configuration";

    @Getter
    final String description = "Since Hazelcast 4.0, Management Center connects to the cluster instead of members sending their state " +
            "to it, so `ManagementCenterConfig` no longer has a URL, an update interval, an enabled flag or mutual " +
            "authentication settings. Calls that set them are removed, and Management Center is pointed at the " +
            "cluster in its own configuration.";

    @Override
    public TreeVisitor<?, ExecutionContext> getVisitor() {
        return Preconditions.check(new UsesType<>(MANAGEMENT_CENTER_CONFIG, false), new JavaVisitor<ExecutionContext>() {
            @Override
            public J visitNewClass(J.NewClass newClass, ExecutionContext ctx) {
                J j = super.visitNewClass(newClass, ctx);
                if (j instanceof J.NewClass && NEW_WITH_URL.matches((J.NewClass) j)) {
                    return JavaTemplate.builder("new ManagementCenterConfig()")
                            .imports(MANAGEMENT_CENTER_CONFIG)
                            .javaParser(Hazelcast5Parser.parser(ctx))
                            .build()
                            .apply(getCursor(), ((J.NewClass) j).getCoordinates().replace());
                }
                return j;
            }

            @Override
            public @Nullable J visitMethodInvocation(J.MethodInvocation method, ExecutionContext ctx) {
                J j = super.visitMethodInvocation(method, ctx);
                if (!(j instanceof J.MethodInvocation)) {
                    return j;
                }
                J.MethodInvocation m = (J.MethodInvocation) j;
                if (!REMOVED_SETTERS.matches(m)) {
                    return m;
                }
                String name = m.getSimpleName();
                if (!"setUrl".equals(name) && !"setUpdateInterval".equals(name) && !"setEnabled".equals(name) &&
                    !"setMutualAuthConfig".equals(name)) {
                    return m;
                }
                if (getCursor().getParentTreeCursor().getValue() instanceof J.Block) {
                    return null;
                }
                J unwrapped = Invocations.unwrap(m);
                return unwrapped == null ? m : unwrapped;
            }
        });
    }
}
