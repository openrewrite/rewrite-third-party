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
import org.openrewrite.Cursor;
import org.openrewrite.ExecutionContext;
import org.openrewrite.Preconditions;
import org.openrewrite.Recipe;
import org.openrewrite.TreeVisitor;
import org.openrewrite.java.ChangeType;
import org.openrewrite.java.JavaTemplate;
import org.openrewrite.java.JavaVisitor;
import org.openrewrite.java.MethodMatcher;
import org.openrewrite.java.search.UsesMethod;
import org.openrewrite.java.search.UsesType;
import org.openrewrite.java.tree.J;
import org.openrewrite.java.tree.TypeUtils;
import org.openrewrite.marker.SearchResult;

import java.util.Arrays;
import java.util.List;

public class MigrateEncryptionSdkKmsMasterKeyProvider extends Recipe {

    private static final String V1_PACKAGE = "com.amazonaws.encryptionsdk.kms.";
    private static final String V2_PACKAGE = "com.amazonaws.encryptionsdk.kmssdkv2.";
    private static final String V1_BUILDER = V1_PACKAGE + "KmsMasterKeyProvider.Builder";
    private static final String V1_CLIENT_SUPPLIER = V1_PACKAGE + "KmsMasterKeyProvider$RegionalClientSupplier";
    private static final String KMS_CLIENT = "software.amazon.awssdk.services.kms.KmsClient";
    private static final String REGION = "software.amazon.awssdk.regions.Region";
    private static final String STATIC_PROVIDER = "software.amazon.awssdk.auth.credentials.StaticCredentialsProvider";

    private static final String CLIENT_SUPPLIER_MESSAGE = "The Encryption SDK's v2 KmsMasterKeyProvider takes a `builderSupplier` " +
            "of a v2 KmsClientBuilder or a `customRegionalClientSupplier` returning a v2 KmsClient for a Region";

    private static final MethodMatcher WITH_CREDENTIALS_PROVIDER = new MethodMatcher(V1_BUILDER + " withCredentials(com.amazonaws.auth.AWSCredentialsProvider)");
    private static final MethodMatcher WITH_CREDENTIALS = new MethodMatcher(V1_BUILDER + " withCredentials(com.amazonaws.auth.AWSCredentials)");
    private static final MethodMatcher WITH_DEFAULT_REGION = new MethodMatcher(V1_BUILDER + " withDefaultRegion(String)");
    private static final MethodMatcher WITH_CLIENT_FACTORY = new MethodMatcher(V1_BUILDER + " with*Client*(..)");

    @Getter
    final String displayName = "Migrate the AWS Encryption SDK's `KmsMasterKeyProvider` builder to its `kmssdkv2` package";

    @Getter
    final String description = "Runs before `software.amazon.awssdk.v2migration.AwsSdkJavaV1ToV2`, which retypes the credentials " +
            "passed to the AWS Encryption SDK's `com.amazonaws.encryptionsdk.kms.KmsMasterKeyProvider` builder to v2 types it does " +
            "not accept. The provider and its master keys move to the `com.amazonaws.encryptionsdk.kmssdkv2` package, which the " +
            "Encryption SDK ships from 2.4.0 on: `withCredentials` becomes a `builderSupplier` of a `KmsClient` builder with those " +
            "credentials, and `withDefaultRegion` becomes `defaultRegion`. A custom client builder or factory, and implementations of " +
            "`RegionalClientSupplier`, are marked, as the v2 provider takes a supplier of a v2 client builder or of a v2 client for a `Region` instead.";

    @Override
    public List<Recipe> getRecipeList() {
        return Arrays.asList(
                new ChangeType(V1_CLIENT_SUPPLIER, V2_PACKAGE + "RegionalClientSupplier", true),
                new ChangeType(V1_PACKAGE + "KmsMasterKeyProvider", V2_PACKAGE + "KmsMasterKeyProvider", true),
                new ChangeType(V1_PACKAGE + "KmsMasterKey", V2_PACKAGE + "KmsMasterKey", true));
    }

    @Override
    public TreeVisitor<?, ExecutionContext> getVisitor() {
        return JavaOnly.check(Preconditions.or(new UsesMethod<>(V1_BUILDER + " with*(..)"), new UsesType<>(V1_CLIENT_SUPPLIER, false)),
                new JavaVisitor<ExecutionContext>() {
                    @Override
                    public J visitClassDeclaration(J.ClassDeclaration classDecl, ExecutionContext ctx) {
                        J.ClassDeclaration c = (J.ClassDeclaration) super.visitClassDeclaration(classDecl, ctx);
                        if (TypeUtils.isAssignableTo(V1_CLIENT_SUPPLIER, c.getType())) {
                            return SearchResult.found(c, CLIENT_SUPPLIER_MESSAGE);
                        }
                        return c;
                    }

                    @Override
                    public J visitMethodInvocation(J.MethodInvocation method, ExecutionContext ctx) {
                        J j = super.visitMethodInvocation(method, ctx);
                        if (!(j instanceof J.MethodInvocation)) {
                            return j;
                        }
                        J.MethodInvocation m = (J.MethodInvocation) j;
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
                            return SearchResult.found(m, CLIENT_SUPPLIER_MESSAGE);
                        }
                        return m;
                    }

                    private J builderCall(String call, J.MethodInvocation m, ExecutionContext ctx) {
                        return JavaTemplate.builder(call)
                                .imports(KMS_CLIENT, REGION, STATIC_PROVIDER)
                                .javaParser(AwsV2Parser.parser(ctx, "aws-core-2", "kms-2", "aws-encryption-sdk-java"))
                                .build()
                                .apply(new Cursor(getCursor().getParentOrThrow(), m), m.getCoordinates().replaceMethod(), m.getArguments().get(0));
                    }
                });
    }
}
