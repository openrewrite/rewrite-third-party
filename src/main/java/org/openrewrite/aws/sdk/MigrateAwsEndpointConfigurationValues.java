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

import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.Value;
import org.jspecify.annotations.Nullable;
import org.openrewrite.*;
import org.openrewrite.java.ChangeType;
import org.openrewrite.java.JavaIsoVisitor;
import org.openrewrite.java.search.UsesType;
import org.openrewrite.java.tree.Expression;
import org.openrewrite.java.tree.J;
import org.openrewrite.java.tree.JavaType;
import org.openrewrite.java.tree.TypeUtils;

import java.util.Collection;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import static java.util.Collections.emptyList;
import static java.util.Collections.emptySet;

/**
 * A v1 {@code EndpointConfiguration} kept as a value, such as a Spring bean, has no v2 type to become. Builder folding only
 * handles one created inline in a client builder chain, so code that only keeps and reads such values gets a generated value
 * class with the same accessors.
 */
@Value
@EqualsAndHashCode(callSuper = false)
public class MigrateAwsEndpointConfigurationValues extends ScanningRecipe<MigrateAwsEndpointConfigurationValues.Accumulator> {

    @Option(displayName = "Generate helpers",
           description = AwsMigrationScope.GENERATE_HELPERS,
           required = false)
    @Nullable
    Boolean generateHelpers;

    private static final String V1_BUILDER = "com.amazonaws.client.builder.AwsClientBuilder";
    private static final String V1_ENDPOINT = V1_BUILDER + "$EndpointConfiguration";

    @Getter
    final String displayName = "Migrate AWS SDK v1 `EndpointConfiguration` values";

    @Getter
    final String description = "Runs before builder folding. Where an `AwsClientBuilder.EndpointConfiguration` is returned, passed or " +
           "kept in a variable but never given to a client builder, it becomes a generated `AwsEndpointConfiguration` holding the " +
           "endpoint and signing region with v1's getters, which builder folding reads when such a value is given to a service " +
           "client builder. Projects that pass a non-inline `EndpointConfiguration` to a generic `AwsClientBuilder`, read it " +
           "back from a builder outside tests or extend `AwsClientBuilder` are left alone.";

    public static class Accumulator extends ShimRoots {
        final Set<String> excludedProjects = ConcurrentHashMap.newKeySet();
    }

    @Override
    public Accumulator getInitialValue(ExecutionContext ctx) {
        return new Accumulator();
    }

    @Override
    public TreeVisitor<?, ExecutionContext> getScanner(Accumulator acc) {
        return new TreeVisitor<Tree, ExecutionContext>() {
            @Override
            public @Nullable Tree visit(@Nullable Tree tree, ExecutionContext ctx) {
                if (tree instanceof SourceFile) {
                    acc.shims.recordExisting((SourceFile) tree);
                }
                if (!(tree instanceof J.CompilationUnit) || !((J.CompilationUnit) tree).getSourcePath().toString().endsWith(".java") ||
                       new UsesType<>(V1_BUILDER + "*", true).visit(tree, ctx) == tree) {
                    return tree;
                }
                J.CompilationUnit cu = (J.CompilationUnit) tree;
                String project = ProjectShims.projectName(cu);
                boolean[] value = {false};
                new JavaIsoVisitor<ExecutionContext>() {
                    @Override
                    public J.MethodDeclaration visitMethodDeclaration(J.MethodDeclaration method, ExecutionContext ctx) {
                        JavaType.Method mt = method.getMethodType();
                        if (mt != null && (isV1(mt.getReturnType()) || mt.getParameterTypes().stream().anyMatch(MigrateAwsEndpointConfigurationValues::isV1))) {
                            value[0] = true;
                        }
                        return super.visitMethodDeclaration(method, ctx);
                    }

                    @Override
                    public J.VariableDeclarations visitVariableDeclarations(J.VariableDeclarations multiVariable, ExecutionContext ctx) {
                        if (isV1(multiVariable.getType())) {
                            value[0] = true;
                        }
                        return super.visitVariableDeclarations(multiVariable, ctx);
                    }

                    @Override
                    public J.ClassDeclaration visitClassDeclaration(J.ClassDeclaration classDecl, ExecutionContext ctx) {
                        if (classDecl.getType() != null && TypeUtils.isAssignableTo(V1_BUILDER, classDecl.getType().getSupertype())) {
                            acc.excludedProjects.add(project);
                        }
                        return super.visitClassDeclaration(classDecl, ctx);
                    }

                    @Override
                    public J.MethodInvocation visitMethodInvocation(J.MethodInvocation method, ExecutionContext ctx) {
                        JavaType.Method mt = method.getMethodType();
                        if (mt != null && TypeUtils.isAssignableTo(V1_BUILDER, mt.getDeclaringType())) {
                            if ("getEndpoint".equals(method.getSimpleName())) {
                                if (!MigrateAwsClientBuilderSubclasses.readsSettingBack(getCursor(), cu)) {
                                    acc.excludedProjects.add(project);
                                }
                            } else if (method.getSimpleName().endsWith("EndpointConfiguration")) {
                                Expression arg = method.getArguments().get(0);
                                // Folding reads a value of the generated class through its getters, but only on a service builder
                                if (method.getArguments().size() != 1 || !(arg instanceof J.NewClass) &&
                                       (method.getSelect() == null || AwsClientChain.v2ClientForV1Builder(method.getSelect().getType()) == null ||
                                              !AwsClientChain.isSideEffectFree(arg) || !folds(method))) {
                                    acc.excludedProjects.add(project);
                                }
                            }
                        }
                        if (mt != null && !mt.getDeclaringType().getFullyQualifiedName().startsWith("com.amazonaws.") &&
                               (isV1(mt.getReturnType()) || mt.getParameterTypes().stream().anyMatch(MigrateAwsEndpointConfigurationValues::isV1))) {
                            acc.reference(project, mt.getDeclaringType().getFullyQualifiedName());
                        }
                        return super.visitMethodInvocation(method, ctx);
                    }

                    // an inline chain folding leaves on v1 would be given the generated class, which its setter doesn't take
                    private boolean folds(J.MethodInvocation method) {
                        Cursor c = getCursor();
                        J.MethodInvocation outermost = method;
                        while (c.getParentTreeCursor().getValue() instanceof J.MethodInvocation &&
                               ((J.MethodInvocation) c.getParentTreeCursor().getValue()).getSelect() == c.getValue() &&
                               AwsClientChain.isChainElement(c.getParentTreeCursor().getValue())) {
                            c = c.getParentTreeCursor();
                            outermost = c.getValue();
                        }
                        Expression root = outermost;
                        while (root instanceof J.MethodInvocation && !AwsClientChain.isRoot((J.MethodInvocation) root)) {
                            root = ((J.MethodInvocation) root).getSelect();
                        }
                        // a builder variable's statements are folded together elsewhere
                        return !(root instanceof J.MethodInvocation) || AwsClientChain.parseChain(outermost, c, emptySet(), false).chain != null;
                    }
                }.visit(cu, ctx);
                if (value[0]) {
                    acc.producer(cu);
                }
                return tree;
            }
        };
    }

    @Override
    public Collection<? extends SourceFile> generate(Accumulator acc, ExecutionContext ctx) {
        // The instance that only edits must place the class where the generating instance does
        acc.producerProjects.removeAll(acc.excludedProjects);
        acc.retainRoots();
        if (Boolean.FALSE.equals(generateHelpers)) {
            return emptyList();
        }
        return acc.shims.generate(AwsEndpointConfigurationShim.SHIM, AwsEndpointConfigurationShim::source, ctx);
    }

    @Override
    public TreeVisitor<?, ExecutionContext> getVisitor(Accumulator acc) {
        return JavaOnly.check(new UsesType<>(V1_ENDPOINT, true), new JavaIsoVisitor<ExecutionContext>() {
            @Override
            public J.CompilationUnit visitCompilationUnit(J.CompilationUnit cu, ExecutionContext ctx) {
                String shim = acc.shimFor(cu, AwsEndpointConfigurationShim.SHIM);
                if (shim == null) {
                    return cu;
                }
                J.CompilationUnit c = (J.CompilationUnit) new ChangeType(V1_ENDPOINT, shim, true).getVisitor().visitNonNull(cu, ctx);
                if (c != cu) {
                    c = (J.CompilationUnit) new RemoveUnusedAwsSdkV1Imports().getVisitor().visitNonNull(c, ctx);
                }
                return c;
            }
        });
    }

    private static boolean isV1(@Nullable JavaType type) {
        return TypeUtils.isOfClassType(type, V1_ENDPOINT);
    }
}
