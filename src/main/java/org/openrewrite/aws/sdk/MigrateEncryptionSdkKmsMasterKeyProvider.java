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
import org.openrewrite.Preconditions;
import org.openrewrite.Recipe;
import org.openrewrite.TreeVisitor;
import org.openrewrite.java.ChangeType;
import org.openrewrite.java.JavaTemplate;
import org.openrewrite.java.JavaVisitor;
import org.openrewrite.java.MethodMatcher;
import org.openrewrite.java.search.UsesType;
import org.openrewrite.java.tree.J;
import org.openrewrite.marker.SearchResult;

import java.util.Arrays;
import java.util.List;

public class MigrateEncryptionSdkKmsMasterKeyProvider extends Recipe {

    private static final String V1_PACKAGE = "com.amazonaws.encryptionsdk.kms.";
    private static final String V2_PACKAGE = "com.amazonaws.encryptionsdk.kmssdkv2.";
    private static final String V1_BUILDER = V1_PACKAGE + "KmsMasterKeyProvider.Builder";
    private static final String V2_BUILDER = V2_PACKAGE + "KmsMasterKeyProvider.Builder";
    private static final String KMS_CLIENT = "software.amazon.awssdk.services.kms.KmsClient";
    private static final String REGION = "software.amazon.awssdk.regions.Region";
    private static final String STATIC_PROVIDER = "software.amazon.awssdk.auth.credentials.StaticCredentialsProvider";

    private static final MethodMatcher WITH_CREDENTIALS_PROVIDER = new MethodMatcher(V1_BUILDER + " withCredentials(com.amazonaws.auth.AWSCredentialsProvider)");
    private static final MethodMatcher WITH_CREDENTIALS = new MethodMatcher(V1_BUILDER + " withCredentials(com.amazonaws.auth.AWSCredentials)");
    private static final MethodMatcher WITH_DEFAULT_REGION = new MethodMatcher(V1_BUILDER + " withDefaultRegion(String)");
    private static final MethodMatcher WITH_CLIENT_FACTORY = new MethodMatcher(V1_BUILDER + " with*Client*(..)");

    // Neither the Encryption SDK nor the v2 KMS client is on the recipe's parser classpath
    private static final String[] STUBS = {
            "package software.amazon.awssdk.services.kms;\n" +
            "public interface KmsClientBuilder {\n" +
            "    KmsClientBuilder credentialsProvider(software.amazon.awssdk.auth.credentials.AwsCredentialsProvider credentialsProvider);\n" +
            "}",
            "package software.amazon.awssdk.services.kms;\n" +
            "public interface KmsClient {\n" +
            "    static KmsClientBuilder builder() { return null; }\n" +
            "}",
            "package com.amazonaws.encryptionsdk.kmssdkv2;\n" +
            "public class KmsMasterKeyProvider {\n" +
            "    public static class Builder {\n" +
            "        public Builder builderSupplier(java.util.function.Supplier<software.amazon.awssdk.services.kms.KmsClientBuilder> supplier) { return this; }\n" +
            "        public Builder defaultRegion(software.amazon.awssdk.regions.Region region) { return this; }\n" +
            "    }\n" +
            "}"
    };

    @Getter
    final String displayName = "Move the AWS Encryption SDK's KMS master key provider to AWS SDK v2";

    @Getter
    final String description = "Runs before `software.amazon.awssdk.v2migration.AwsSdkJavaV1ToV2`, which retypes the credentials " +
            "passed to the AWS Encryption SDK's `com.amazonaws.encryptionsdk.kms.KmsMasterKeyProvider` builder to v2 types it does " +
            "not accept. The provider and its master keys move to the `com.amazonaws.encryptionsdk.kmssdkv2` package, which the " +
            "Encryption SDK ships from 2.4.0 on: `withCredentials` becomes a `builderSupplier` of a `KmsClient` builder with those " +
            "credentials, and `withDefaultRegion` becomes `defaultRegion`. A custom client builder or factory is marked, as the " +
            "v2 provider takes a supplier of a v2 client builder instead.";

    @Override
    public List<Recipe> getRecipeList() {
        return Arrays.asList(
                new ChangeType(V1_PACKAGE + "KmsMasterKeyProvider", V2_PACKAGE + "KmsMasterKeyProvider", true),
                new ChangeType(V1_PACKAGE + "KmsMasterKey", V2_PACKAGE + "KmsMasterKey", true));
    }

    @Override
    public TreeVisitor<?, ExecutionContext> getVisitor() {
        return JavaOnly.check(Preconditions.or(new UsesType<>(V1_PACKAGE + "KmsMasterKeyProvider", true),
                        new UsesType<>(V1_PACKAGE + "KmsMasterKey", false)),
                new JavaVisitor<ExecutionContext>() {
                    @Override
                    public J visitMethodInvocation(J.MethodInvocation method, ExecutionContext ctx) {
                        J j = super.visitMethodInvocation(method, ctx);
                        if (!(j instanceof J.MethodInvocation)) {
                            return j;
                        }
                        J.MethodInvocation m = (J.MethodInvocation) j;
                        if (m.getSelect() == null) {
                            return m;
                        }
                        if (WITH_CREDENTIALS_PROVIDER.matches(m)) {
                            maybeAddImport(KMS_CLIENT);
                            return builderCall("builderSupplier(() -> KmsClient.builder().credentialsProvider(#{any()}))", m, ctx);
                        }
                        if (WITH_CREDENTIALS.matches(m)) {
                            maybeAddImport(KMS_CLIENT);
                            maybeAddImport(STATIC_PROVIDER);
                            return builderCall("builderSupplier(() -> KmsClient.builder().credentialsProvider(StaticCredentialsProvider.create(#{any()})))", m, ctx);
                        }
                        if (WITH_DEFAULT_REGION.matches(m)) {
                            maybeAddImport(REGION);
                            return builderCall("defaultRegion(Region.of(#{any(String)}))", m, ctx);
                        }
                        if (WITH_CLIENT_FACTORY.matches(m)) {
                            return SearchResult.found(m, "The Encryption SDK's v2 KmsMasterKeyProvider takes a `builderSupplier` of a v2 " +
                                                         "KmsClientBuilder or a `customRegionalClientSupplier` returning a v2 KmsClient");
                        }
                        return m;
                    }

                    private J builderCall(String call, J.MethodInvocation m, ExecutionContext ctx) {
                        J.MethodInvocation replaced = JavaTemplate.builder("#{any(" + V2_BUILDER + ")}." + call)
                                .imports(KMS_CLIENT, REGION, STATIC_PROVIDER)
                                .javaParser(AwsV2Parser.parser(ctx).dependsOn(STUBS))
                                .build()
                                .apply(getCursor(), m.getCoordinates().replace(), m.getSelect(), m.getArguments().get(0));
                        // Keeps the line break before the call in a chain
                        return replaced.getPadding().withSelect(m.getPadding().getSelect());
                    }
                });
    }
}
