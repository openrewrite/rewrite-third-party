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

import java.util.regex.Pattern;

/**
 * Every v1 client has {@code shutdown()}, and every v2 client {@code close()} in its place. v2-migration renames the call only
 * on {@code AmazonS3}, and moves the receiver of every other client to its v2 type, where {@code shutdown()} does not exist.
 */
public class MigrateAwsClientShutdown extends Recipe {

    private static final Pattern V2_CLIENT = Pattern.compile("software\\.amazon\\.awssdk\\.services\\.[a-z0-9.]+\\.[A-Z][A-Za-z0-9]*Client");

    @Getter
    final String displayName = "Close AWS SDK v2 clients that v1 code shut down";

    @Getter
    final String description = "Runs after `software.amazon.awssdk.v2migration.AwsSdkJavaV1ToV2`, which moves a v1 client to its v2 " +
            "type but renames `shutdown()` to `close()` only on `AmazonS3`. Renames the `shutdown()` left on every other v2 " +
            "service client, sync or async.";

    @Override
    public TreeVisitor<?, ExecutionContext> getVisitor() {
        return JavaOnly.check(new UsesType<>("software.amazon.awssdk.services..*", true), new JavaIsoVisitor<ExecutionContext>() {
            @Override
            public J.MethodInvocation visitMethodInvocation(J.MethodInvocation method, ExecutionContext ctx) {
                J.MethodInvocation m = super.visitMethodInvocation(method, ctx);
                if (!"shutdown".equals(m.getSimpleName()) || m.getSelect() == null ||
                    !(m.getArguments().isEmpty() || m.getArguments().get(0) instanceof J.Empty)) {
                    return m;
                }
                JavaType.Method mt = m.getMethodType();
                if (!isV2Client(mt == null ? null : mt.getDeclaringType()) && !isV2Client(m.getSelect().getType())) {
                    return m;
                }
                JavaType.Method close = mt == null ? null : mt.withName("close");
                return m.withName(m.getName().withSimpleName("close").withType(close)).withMethodType(close);
            }
        });
    }

    private static boolean isV2Client(@Nullable JavaType type) {
        JavaType.FullyQualified fq = TypeUtils.asFullyQualified(type);
        return fq != null && (V2_CLIENT.matcher(fq.getFullyQualifiedName()).matches() ||
                              TypeUtils.isAssignableTo("software.amazon.awssdk.core.SdkClient", fq));
    }
}
