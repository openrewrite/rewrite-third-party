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
import org.openrewrite.Preconditions;
import org.openrewrite.Recipe;
import org.openrewrite.TreeVisitor;
import org.openrewrite.internal.ListUtils;
import org.openrewrite.java.JavaIsoVisitor;
import org.openrewrite.java.tree.*;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Puts S3 v1 streaming requests in the forms v2-migration converts: it moves a {@code putObject} upload's content and
 * metadata into the {@code RequestBody} of a v2 {@code putObject} only for the client's own overloads, and it converts
 * {@code S3Object.getObjectContent()} but not the {@code S3ObjectInputStream} type that holds it.
 */
public class PrepareS3StreamingRequests extends Recipe {

    private static final String AMAZON_S3 = "com.amazonaws.services.s3.AmazonS3";
    private static final String V1_MODEL = "com.amazonaws.services.s3.model.";
    private static final String PUT_OBJECT_REQUEST = V1_MODEL + "PutObjectRequest";
    private static final String S3_OBJECT_INPUT_STREAM = V1_MODEL + "S3ObjectInputStream";
    private static final Set<String> INPUT_STREAM_METHODS = new HashSet<>(Arrays.asList(
            "available", "close", "mark", "markSupported", "read", "readAllBytes", "readNBytes", "reset", "skip",
            "skipNBytes", "transferTo"));

    @Getter
    final String displayName = "Prepare S3 v1 streaming requests for AWS's v2 migration";

    @Getter
    final String description = "Runs before `software.amazon.awssdk.v2migration.AwsSdkJavaV1ToV2`, which converts " +
            "`putObject(bucket, key, file)` and `putObject(bucket, key, input, metadata)` into a v2 request and `RequestBody`, but " +
            "turns `putObject(new PutObjectRequest(bucket, key, input, metadata))` into an upload of an empty body. Such a call, " +
            "and one passed a request declared just before it for that call only, becomes the matching overload. Variables of " +
            "type `S3ObjectInputStream`, which v2 does not have, become `InputStream`s where nothing but `InputStream`'s " +
            "methods is called on them, as v2's `ResponseInputStream` is one.";

    @Override
    public TreeVisitor<?, ExecutionContext> getVisitor() {
        return Preconditions.check(Preconditions.or(
                V2MigrationScope.javaFilesUsing(PUT_OBJECT_REQUEST),
                V2MigrationScope.javaFilesUsing(S3_OBJECT_INPUT_STREAM)), new JavaIsoVisitor<ExecutionContext>() {

            @Override
            public J.Block visitBlock(J.Block block, ExecutionContext ctx) {
                J.Block b = super.visitBlock(block, ctx);
                List<Statement> statements = b.getStatements();
                for (int i = 0; i + 1 < statements.size(); i++) {
                    J.MethodInvocation put = adjacentPut(statements.get(i), statements.get(i + 1), b);
                    if (put != null) {
                        List<Statement> merged = new ArrayList<>(statements);
                        merged.set(i + 1, put.withPrefix(statements.get(i).getPrefix()));
                        merged.remove(i);
                        return b.withStatements(merged);
                    }
                }
                return b;
            }

            @Override
            public J.MethodInvocation visitMethodInvocation(J.MethodInvocation method, ExecutionContext ctx) {
                J.MethodInvocation m = super.visitMethodInvocation(method, ctx);
                if (m.getArguments().size() == 1 && m.getArguments().get(0) instanceof J.NewClass &&
                    !V2MigrationScope.isMockitoStubbedOrVerified(getCursor())) {
                    J.MethodInvocation overload = toOverload(m, (J.NewClass) m.getArguments().get(0));
                    return overload == null ? m : overload;
                }
                return m;
            }

            @Override
            public J.VariableDeclarations visitVariableDeclarations(J.VariableDeclarations multiVariable, ExecutionContext ctx) {
                J.VariableDeclarations v = super.visitVariableDeclarations(multiVariable, ctx);
                if (!(v.getTypeExpression() instanceof J.Identifier) || !TypeUtils.isOfClassType(v.getType(), S3_OBJECT_INPUT_STREAM) ||
                    v.getVariables().stream().anyMatch(var -> var.getInitializer() instanceof J.NewClass ||
                                                              usesS3ObjectInputStreamApi(var.getSimpleName()))) {
                    return v;
                }
                JavaType.FullyQualified inputStream = JavaType.ShallowClass.build("java.io.InputStream");
                maybeRemoveImport(S3_OBJECT_INPUT_STREAM);
                maybeAddImport("java.io.InputStream");
                return v.withTypeExpression(((J.Identifier) v.getTypeExpression()).withSimpleName("InputStream").withType(inputStream))
                        .withVariables(ListUtils.map(v.getVariables(), var -> var.withType(inputStream)
                                .withName(var.getName().withType(inputStream)
                                        .withFieldType(var.getName().getFieldType() == null ? null :
                                                var.getName().getFieldType().withType(inputStream)))));
            }

            /**
             * Whether a variable of the scope is used for more than {@code InputStream}'s methods, such as {@code abort()}.
             */
            private boolean usesS3ObjectInputStreamApi(String name) {
                J scope = getCursor().dropParentUntil(p -> p instanceof J.Block || p instanceof J.ClassDeclaration ||
                                                           p instanceof J.MethodDeclaration || p instanceof JavaSourceFile).getValue();
                AtomicInteger uses = new AtomicInteger();
                new JavaIsoVisitor<AtomicInteger>() {
                    @Override
                    public J.MethodInvocation visitMethodInvocation(J.MethodInvocation method, AtomicInteger u) {
                        if (method.getSelect() instanceof J.Identifier &&
                            ((J.Identifier) method.getSelect()).getSimpleName().equals(name) &&
                            !INPUT_STREAM_METHODS.contains(method.getSimpleName())) {
                            u.incrementAndGet();
                        }
                        return super.visitMethodInvocation(method, u);
                    }
                }.visit(scope, uses);
                return uses.get() > 0;
            }
        });
    }

    /**
     * {@code PutObjectRequest r = new PutObjectRequest(..); s3.putObject(r);} where nothing else uses {@code r}.
     */
    private static J.@Nullable MethodInvocation adjacentPut(Statement declaration, Statement next, J.Block block) {
        if (!(declaration instanceof J.VariableDeclarations) || !(next instanceof J.MethodInvocation)) {
            return null;
        }
        J.VariableDeclarations v = (J.VariableDeclarations) declaration;
        J.MethodInvocation put = (J.MethodInvocation) next;
        if (v.getVariables().size() != 1 || !(v.getVariables().get(0).getInitializer() instanceof J.NewClass) ||
            put.getArguments().size() != 1 || !(put.getArguments().get(0) instanceof J.Identifier)) {
            return null;
        }
        String name = v.getVariables().get(0).getSimpleName();
        if (!name.equals(((J.Identifier) put.getArguments().get(0)).getSimpleName())) {
            return null;
        }
        AtomicInteger references = new AtomicInteger();
        new JavaIsoVisitor<AtomicInteger>() {
            @Override
            public J.Identifier visitIdentifier(J.Identifier identifier, AtomicInteger r) {
                if (identifier.getSimpleName().equals(name) && identifier.getFieldType() != null) {
                    r.incrementAndGet();
                }
                return identifier;
            }
        }.visit(block, references);
        // The declaration's name and the call's argument
        if (references.get() != 2) {
            return null;
        }
        J.NewClass request = (J.NewClass) v.getVariables().get(0).getInitializer();
        return toOverload(put.withArguments(ListUtils.map(put.getArguments(), a -> request.withPrefix(a.getPrefix()))), request);
    }

    /**
     * {@code s3.putObject(new PutObjectRequest(bucket, key, file))} as {@code s3.putObject(bucket, key, file)}, and likewise
     * with an input stream and its metadata.
     */
    private static J.@Nullable MethodInvocation toOverload(J.MethodInvocation put, J.NewClass request) {
        JavaType.Method putType = put.getMethodType();
        JavaType.Method constructor = request.getConstructorType();
        if (!"putObject".equals(put.getSimpleName()) || putType == null || constructor == null || request.getBody() != null ||
            !TypeUtils.isAssignableTo(AMAZON_S3, putType.getDeclaringType()) ||
            !TypeUtils.isOfClassType(request.getType(), PUT_OBJECT_REQUEST)) {
            return null;
        }
        List<JavaType> params = constructor.getParameterTypes();
        boolean file = params.size() == 3 && TypeUtils.isOfClassType(params.get(2), "java.io.File");
        boolean stream = params.size() == 4 && TypeUtils.isOfClassType(params.get(2), "java.io.InputStream") &&
                         TypeUtils.isOfClassType(params.get(3), V1_MODEL + "ObjectMetadata");
        if (!file && !stream || !TypeUtils.isOfClassType(params.get(0), "java.lang.String") ||
            !TypeUtils.isOfClassType(params.get(1), "java.lang.String")) {
            return null;
        }
        JavaType.Method overload = null;
        for (JavaType.Method candidate : putType.getDeclaringType().getMethods()) {
            if ("putObject".equals(candidate.getName()) && candidate.getParameterTypes().size() == params.size() &&
                TypeUtils.isOfType(candidate.getParameterTypes().get(2), params.get(2))) {
                overload = candidate;
            }
        }
        if (overload == null) {
            return null;
        }
        List<Expression> args = request.getArguments();
        Space first = put.getArguments().get(0).getPrefix();
        return put.withArguments(ListUtils.mapFirst(args, a -> a.withPrefix(first)))
                .withMethodType(overload)
                .withName(put.getName().withType(overload));
    }
}
