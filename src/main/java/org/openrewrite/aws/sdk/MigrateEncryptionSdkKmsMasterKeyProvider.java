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
import org.openrewrite.java.JavaIsoVisitor;
import org.openrewrite.java.JavaTemplate;
import org.openrewrite.java.JavaVisitor;
import org.openrewrite.java.MethodMatcher;
import org.openrewrite.java.search.UsesMethod;
import org.openrewrite.java.search.UsesType;
import org.openrewrite.java.tree.Expression;
import org.openrewrite.java.tree.J;
import org.openrewrite.java.tree.JavaType;
import org.openrewrite.java.tree.TypeUtils;
import org.openrewrite.marker.SearchResult;

import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

import static java.util.stream.Collectors.toList;

public class MigrateEncryptionSdkKmsMasterKeyProvider extends Recipe {

    private static final String V1_PACKAGE = "com.amazonaws.encryptionsdk.kms.";
    private static final String V2_PACKAGE = "com.amazonaws.encryptionsdk.kmssdkv2.";
    private static final List<String> V1_BUILDERS = Arrays.asList(
            V1_PACKAGE + "KmsMasterKeyProvider.Builder", V1_PACKAGE + "AwsKmsMrkAwareMasterKeyProvider.Builder");
    private static final String V1_CLIENT_SUPPLIER = V1_PACKAGE + "KmsMasterKeyProvider$RegionalClientSupplier";
    private static final String KMS_CLIENT = "software.amazon.awssdk.services.kms.KmsClient";
    private static final String REGION = "software.amazon.awssdk.regions.Region";
    private static final String STATIC_PROVIDER = "software.amazon.awssdk.auth.credentials.StaticCredentialsProvider";

    private static final String CLIENT_SUPPLIER_MESSAGE = "The Encryption SDK's v2 KmsMasterKeyProvider takes a `builderSupplier` " +
            "of a v2 KmsClientBuilder or a `customRegionalClientSupplier` returning a v2 KmsClient for a Region";

    private static final String REASSIGNED_CREDENTIALS_MESSAGE = "The v2 provider reads the credentials in a `builderSupplier` " +
            "lambda: assign them to an effectively final variable first";

    private static final List<MethodMatcher> WITH_CREDENTIALS_PROVIDER = builderMethods("withCredentials(com.amazonaws.auth.AWSCredentialsProvider)");
    private static final List<MethodMatcher> WITH_CREDENTIALS = builderMethods("withCredentials(com.amazonaws.auth.AWSCredentials)");
    private static final List<MethodMatcher> WITH_DEFAULT_REGION = builderMethods("withDefaultRegion(String)");
    private static final List<MethodMatcher> WITH_DISCOVERY_MRK_REGION = builderMethods("withDiscoveryMrkRegion(String)");
    private static final List<MethodMatcher> WITH_CLIENT_FACTORY = builderMethods("with*Client*(..)");

    @Getter
    final String displayName = "Migrate the AWS Encryption SDK's KMS master key provider builders to its `kmssdkv2` package";

    @Getter
    final String description = "Runs before `software.amazon.awssdk.v2migration.AwsSdkJavaV1ToV2`, which retypes the credentials " +
            "passed to the AWS Encryption SDK's `com.amazonaws.encryptionsdk.kms.KmsMasterKeyProvider` builder to v2 types it does " +
            "not accept. The provider and its master keys move to the `com.amazonaws.encryptionsdk.kmssdkv2` package, which the " +
            "Encryption SDK ships from 2.4.0 on, as does the multi-Region aware `AwsKmsMrkAwareMasterKeyProvider`: `withCredentials` " +
            "becomes a `builderSupplier` of a `KmsClient` builder with those credentials, and `withDefaultRegion` and " +
            "`withDiscoveryMrkRegion` become `defaultRegion` and `discoveryMrkRegion`. A custom client builder or factory, and " +
            "implementations of `RegionalClientSupplier`, are marked, as the v2 provider takes a supplier of a v2 client builder or " +
            "of a v2 client for a `Region` instead.";

    @Override
    public List<Recipe> getRecipeList() {
        return Arrays.asList(
                new ChangeType(V1_CLIENT_SUPPLIER, V2_PACKAGE + "RegionalClientSupplier", true),
                new ChangeType(V1_PACKAGE + "KmsMasterKeyProvider", V2_PACKAGE + "KmsMasterKeyProvider", true),
                new ChangeType(V1_PACKAGE + "KmsMasterKey", V2_PACKAGE + "KmsMasterKey", true),
                new ChangeType(V1_PACKAGE + "AwsKmsMrkAwareMasterKeyProvider", V2_PACKAGE + "AwsKmsMrkAwareMasterKeyProvider", true),
                new ChangeType(V1_PACKAGE + "AwsKmsMrkAwareMasterKey", V2_PACKAGE + "AwsKmsMrkAwareMasterKey", true));
    }

    @Override
    public TreeVisitor<?, ExecutionContext> getVisitor() {
        return JavaOnly.check(Preconditions.or(new UsesMethod<>(V1_BUILDERS.get(0) + " with*(..)"),
                        new UsesMethod<>(V1_BUILDERS.get(1) + " with*(..)"), new UsesType<>(V1_CLIENT_SUPPLIER, false)),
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
                    public J visitNewClass(J.NewClass newClass, ExecutionContext ctx) {
                        J j = super.visitNewClass(newClass, ctx);
                        if (j instanceof J.NewClass && ((J.NewClass) j).getBody() != null &&
                            TypeUtils.isAssignableTo(V1_CLIENT_SUPPLIER, ((J.NewClass) j).getType()) && !isClientFactoryArgument()) {
                            return SearchResult.found(j, CLIENT_SUPPLIER_MESSAGE);
                        }
                        return j;
                    }

                    @Override
                    public J visitLambda(J.Lambda lambda, ExecutionContext ctx) {
                        J j = super.visitLambda(lambda, ctx);
                        if (TypeUtils.isOfClassType(lambda.getType(), V1_CLIENT_SUPPLIER) && !isClientFactoryArgument()) {
                            return SearchResult.found(j, CLIENT_SUPPLIER_MESSAGE);
                        }
                        return j;
                    }

                    private boolean isClientFactoryArgument() {
                        Object parent = getCursor().getParentTreeCursor().getValue();
                        return parent instanceof J.MethodInvocation && matches(WITH_CLIENT_FACTORY, (J.MethodInvocation) parent);
                    }

                    @Override
                    public J visitMethodInvocation(J.MethodInvocation method, ExecutionContext ctx) {
                        J j = super.visitMethodInvocation(method, ctx);
                        if (!(j instanceof J.MethodInvocation)) {
                            return j;
                        }
                        J.MethodInvocation m = (J.MethodInvocation) j;
                        if ((matches(WITH_CREDENTIALS_PROVIDER, m) || matches(WITH_CREDENTIALS, m)) &&
                            isReassignedLocal(m.getArguments().get(0))) {
                            return SearchResult.found(m, REASSIGNED_CREDENTIALS_MESSAGE);
                        }
                        if (matches(WITH_CREDENTIALS_PROVIDER, m)) {
                            maybeAddImport(KMS_CLIENT);
                            return builderCall("builderSupplier(() -> KmsClient.builder().credentialsProvider(#{any()}))", m, ctx);
                        }
                        if (matches(WITH_CREDENTIALS, m)) {
                            maybeAddImport(KMS_CLIENT);
                            maybeAddImport(STATIC_PROVIDER);
                            return builderCall("builderSupplier(() -> KmsClient.builder().credentialsProvider(StaticCredentialsProvider.create(#{any()})))", m, ctx);
                        }
                        if (matches(WITH_DEFAULT_REGION, m)) {
                            maybeAddImport(REGION);
                            return builderCall("defaultRegion(Region.of(#{any(String)}))", m, ctx);
                        }
                        if (matches(WITH_DISCOVERY_MRK_REGION, m)) {
                            maybeAddImport(REGION);
                            return builderCall("discoveryMrkRegion(Region.of(#{any(String)}))", m, ctx);
                        }
                        if (matches(WITH_CLIENT_FACTORY, m)) {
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

                    private boolean isReassignedLocal(Expression argument) {
                        if (!(argument instanceof J.Identifier)) {
                            return false;
                        }
                        JavaType.Variable variable = ((J.Identifier) argument).getFieldType();
                        J.MethodDeclaration method = getCursor().firstEnclosing(J.MethodDeclaration.class);
                        if (variable == null || !(variable.getOwner() instanceof JavaType.Method) || method == null) {
                            return false;
                        }
                        return new JavaIsoVisitor<AtomicBoolean>() {
                            @Override
                            public J.Assignment visitAssignment(J.Assignment assignment, AtomicBoolean found) {
                                found.compareAndSet(false, isVariable(assignment.getVariable()));
                                return super.visitAssignment(assignment, found);
                            }

                            @Override
                            public J.AssignmentOperation visitAssignmentOperation(J.AssignmentOperation assignOp, AtomicBoolean found) {
                                found.compareAndSet(false, isVariable(assignOp.getVariable()));
                                return super.visitAssignmentOperation(assignOp, found);
                            }

                            private boolean isVariable(Expression e) {
                                JavaType.Variable assigned = e instanceof J.Identifier ? ((J.Identifier) e).getFieldType() : null;
                                return assigned != null && assigned.getName().equals(variable.getName()) &&
                                       TypeUtils.isOfType(assigned.getOwner(), variable.getOwner());
                            }
                        }.reduce(method, new AtomicBoolean()).get();
                    }
                });
    }

    private static List<MethodMatcher> builderMethods(String method) {
        return V1_BUILDERS.stream().map(builder -> new MethodMatcher(builder + " " + method)).collect(toList());
    }

    private static boolean matches(List<MethodMatcher> matchers, J.MethodInvocation m) {
        return matchers.stream().anyMatch(matcher -> matcher.matches(m));
    }
}
