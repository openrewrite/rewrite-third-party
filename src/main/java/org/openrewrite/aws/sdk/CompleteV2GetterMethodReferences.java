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
import org.openrewrite.ExecutionContext;
import org.openrewrite.Recipe;
import org.openrewrite.TreeVisitor;
import org.openrewrite.java.JavaIsoVisitor;
import org.openrewrite.java.search.UsesType;
import org.openrewrite.java.tree.J;
import software.amazon.awssdk.v2migration.internal.utils.NamingUtils;
import software.amazon.awssdk.v2migration.internal.utils.S3TransformUtils;
import software.amazon.awssdk.v2migration.internal.utils.SdkTypeUtils;

public class CompleteV2GetterMethodReferences extends Recipe {

    @Getter
    final String displayName = "Rename getter method references on AWS SDK v2 models";

    @Getter
    final String description = "Runs after `software.amazon.awssdk.v2migration.AwsSdkJavaV1ToV2`, which renames v1 getters " +
            "such as `getKey()` to v2's fluent `key()` where they are called, but leaves method references such as " +
            "`S3ObjectSummary::getKey`, which it retypes to `S3Object::getKey`, a method v2 does not have. Applies the same " +
            "renaming to method references on v2 model types.";

    @Override
    public TreeVisitor<?, ExecutionContext> getVisitor() {
        return JavaOnly.check(new UsesType<>("software.amazon.awssdk.services..*", false), new JavaIsoVisitor<ExecutionContext>() {
            @Override
            public J.MemberReference visitMemberReference(J.MemberReference memberRef, ExecutionContext ctx) {
                J.MemberReference mr = super.visitMemberReference(memberRef, ctx);
                String name = mr.getReference().getSimpleName();
                if (!NamingUtils.isGetter(name) || !SdkTypeUtils.isV2ModelClass(mr.getContaining().getType())) {
                    return mr;
                }
                String v2Name = NamingUtils.removeGet(S3TransformUtils.changeBucketNameToBucket(name));
                return mr.withReference(mr.getReference().withSimpleName(v2Name))
                        .withMethodType(mr.getMethodType() == null ? null : mr.getMethodType().withName(v2Name));
            }
        });
    }
}
