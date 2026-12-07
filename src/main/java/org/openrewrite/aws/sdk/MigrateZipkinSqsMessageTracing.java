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
import org.openrewrite.aws.sdk.table.AwsSdkV1Remnants;
import org.openrewrite.internal.StringUtils;
import org.openrewrite.java.ChangeMethodName;
import org.openrewrite.java.ChangeType;
import org.openrewrite.java.JavaIsoVisitor;
import org.openrewrite.java.MethodMatcher;
import org.openrewrite.java.search.UsesType;
import org.openrewrite.java.tree.Expression;
import org.openrewrite.java.tree.J;
import org.openrewrite.java.tree.JavaSourceFile;
import org.openrewrite.java.tree.JavaType;
import org.openrewrite.java.tree.TypeUtils;
import org.openrewrite.marker.SearchResult;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

import static java.util.Collections.emptyList;
import static java.util.Collections.singletonList;

// Runs after v2-migration because the interceptor can only be attached to a v2 builder
@Value
@EqualsAndHashCode(callSuper = false)
public class MigrateZipkinSqsMessageTracing extends ScanningRecipe<MigrateZipkinSqsMessageTracing.Accumulator> {

    @Option(displayName = "Generate helpers",
            description = AwsMigrationScope.GENERATE_HELPERS,
            required = false)
    @Nullable
    Boolean generateHelpers;

    private static final String V1_PACKAGE = "brave.instrumentation.aws.sqs.";
    static final String V1_TRACING = V1_PACKAGE + "SqsMessageTracing";
    private static final MethodMatcher REQUEST_HANDLER = new MethodMatcher(V1_TRACING + " requestHandler()");
    private static final String GROUP_ID = "io.zipkin.aws";
    private static final String ARTIFACT_ID = "brave-instrumentation-aws-java-sdk-sqs";
    static final String SHIM = "SqsMessageTracing";
    // the v1 type as it is once renamed, for the template
    private static final String STUB = "package brave.instrumentation.aws.sqs; public class SqsMessageTracing { " +
                                       "public software.amazon.awssdk.core.interceptor.ExecutionInterceptor executionInterceptor() { return null; } }";

    @Getter
    final String displayName = "Migrate zipkin-aws `SqsMessageTracing` to AWS SDK v2";

    @Getter
    final String description = "zipkin-aws' `SqsMessageTracing` puts the trace context on sent SQS messages through an AWS SDK " +
                               "v1 request handler, and zipkin-aws has no AWS SDK v2 counterpart. It becomes a generated " +
                               "`SqsMessageTracing` of the same shape whose `executionInterceptor()` does the same on a v2 client, " +
                               "and `withRequestHandlers(tracing.requestHandler())` becomes that interceptor added to the " +
                               "builder's `ClientOverrideConfiguration`. The zipkin-aws dependency is removed from modules " +
                               "where nothing else, such as Kotlin sources, still uses it.";

    private static final String UNMOVED = "zipkin-aws' request handler is now an AWS SDK v2 `ExecutionInterceptor`, which this " +
                                          "call cannot take: add it to the client's `ClientOverrideConfiguration`";

    @Getter
    transient AwsSdkV1Remnants remnants = new AwsSdkV1Remnants(this);

    public static class Accumulator implements AwsMigrationScope.Limitable {
        final ProjectShims shims = new ProjectShims();
        // non-Java sources using zipkin-aws, which are not migrated
        final Set<Path> unmigrated = ConcurrentHashMap.newKeySet();
        // Java sources using zipkin-aws, to their project, which are migrated where a helper is placed for it
        final Map<Path, String> javaUses = new ConcurrentHashMap<>();

        @Override
        public void limitTo(AwsMigrationScope scope) {
            shims.limitTo(scope);
        }

        boolean keepsDependency(Path module) {
            for (Path p : unmigrated) {
                if (module.toString().isEmpty() || p.startsWith(module)) {
                    return true;
                }
            }
            for (Map.Entry<Path, String> use : javaUses.entrySet()) {
                if ((module.toString().isEmpty() || use.getKey().startsWith(module)) && shims.fqnForProject(use.getValue(), SHIM) == null) {
                    return true;
                }
            }
            return false;
        }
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
                if (tree instanceof JavaSourceFile && !BuildFiles.isGradleBuild((SourceFile) tree) &&
                    new UsesType<>(V1_TRACING, false).visit(tree, ctx) != tree) {
                    JavaSourceFile s = (JavaSourceFile) tree;
                    if (s instanceof J.CompilationUnit && s.getSourcePath().toString().endsWith(".java")) {
                        acc.shims.require((J.CompilationUnit) s);
                        acc.javaUses.put(s.getSourcePath(), ProjectShims.projectName((J.CompilationUnit) s));
                    } else {
                        acc.unmigrated.add(s.getSourcePath());
                    }
                }
                // the artifact's other types have no generated counterpart, so their modules keep it
                if (tree instanceof JavaSourceFile && !BuildFiles.isGradleBuild((SourceFile) tree) &&
                    ((JavaSourceFile) tree).getTypesInUse().getTypesInUse().stream().anyMatch(t -> t instanceof JavaType.FullyQualified &&
                            ((JavaType.FullyQualified) t).getFullyQualifiedName().startsWith(V1_PACKAGE) &&
                            !TypeUtils.isOfClassType(t, V1_TRACING))) {
                    acc.unmigrated.add(((JavaSourceFile) tree).getSourcePath());
                }
                return tree;
            }
        };
    }

    @Override
    public Collection<? extends SourceFile> generate(Accumulator acc, ExecutionContext ctx) {
        if (Boolean.FALSE.equals(generateHelpers)) {
            return emptyList();
        }
        return acc.shims.generate(SHIM, MigrateZipkinSqsMessageTracing::source, AwsV2Parser.parser(ctx, "sqs-2"), ctx);
    }

    @Override
    public TreeVisitor<?, ExecutionContext> getVisitor(Accumulator acc) {
        TreeVisitor<?, ExecutionContext> java = javaVisitor(acc.shims);
        return new TreeVisitor<Tree, ExecutionContext>() {
            @Override
            public @Nullable Tree visit(@Nullable Tree tree, ExecutionContext ctx) {
                if (!(tree instanceof SourceFile)) {
                    return tree;
                }
                SourceFile s = (SourceFile) tree;
                if (BuildFiles.isMavenPom(s)) {
                    return acc.keepsDependency(BuildFiles.moduleDir(s)) ? s :
                            new org.openrewrite.maven.RemoveDependency(GROUP_ID, ARTIFACT_ID, null).getVisitor().visitNonNull(s, ctx);
                }
                if (BuildFiles.isGradleBuild(s)) {
                    return acc.keepsDependency(BuildFiles.moduleDir(s)) ? s :
                            new org.openrewrite.gradle.RemoveDependency(GROUP_ID, ARTIFACT_ID, null).getVisitor().visitNonNull(s, ctx);
                }
                return java.visit(tree, ctx);
            }
        };
    }

    private TreeVisitor<?, ExecutionContext> javaVisitor(ProjectShims acc) {
        return JavaOnly.check(new UsesType<>(V1_TRACING, false), new RequestHandlerInterceptors() {
            @Override
            public J.CompilationUnit visitCompilationUnit(J.CompilationUnit cu, ExecutionContext ctx) {
                J.CompilationUnit c = super.visitCompilationUnit(cu, ctx);
                String shim = acc.fqn(cu, SHIM);
                if (shim != null) {
                    // Handlers left in a call that was not converted, such as one taking several handlers
                    c = (J.CompilationUnit) new JavaIsoVisitor<ExecutionContext>() {
                        @Override
                        public J.MethodInvocation visitMethodInvocation(J.MethodInvocation method, ExecutionContext ctx) {
                            J.MethodInvocation m = super.visitMethodInvocation(method, ctx);
                            if (!REQUEST_HANDLER.matches(m)) {
                                return m;
                            }
                            remnants.insertRow(ctx, new AwsSdkV1Remnants.Row(cu.getSourcePath().toString(), "code",
                                    m.printTrimmed(getCursor().getParentOrThrow()), AwsSdkV1Remnants.UNMIGRATABLE, UNMOVED));
                            return SearchResult.found(m, UNMOVED);
                        }
                    }.visitNonNull(c, ctx, getCursor().getParentOrThrow());
                    doAfterVisit(new ChangeMethodName(V1_TRACING + " requestHandler()", "executionInterceptor", null, null).getVisitor());
                    doAfterVisit(new ChangeType(V1_TRACING, shim, true).getVisitor());
                }
                return c;
            }

            @Override
            RequestHandlerInterceptors.@Nullable Interceptor interceptor(Expression handler) {
                if (!(handler instanceof J.MethodInvocation) || !"requestHandler".equals(((J.MethodInvocation) handler).getSimpleName()) ||
                    ((J.MethodInvocation) handler).getSelect() == null ||
                    !TypeUtils.isOfClassType(((J.MethodInvocation) handler).getSelect().getType(), V1_TRACING) ||
                    acc.fqn(getCursor().firstEnclosingOrThrow(J.CompilationUnit.class), SHIM) == null) {
                    return null;
                }
                return new Interceptor("#{any(" + V1_TRACING + ")}.executionInterceptor()",
                        singletonList(((J.MethodInvocation) handler).getSelect()), new String[0], STUB);
            }

            @Override
            void cleanUpImports() {
            }
        });
    }

    static String source(String pkg) {
        try (InputStream in = MigrateZipkinSqsMessageTracing.class.getResourceAsStream("/META-INF/rewrite/aws-sdk/" + SHIM + ".java.template")) {
            return StringUtils.readFully(Objects.requireNonNull(in), StandardCharsets.UTF_8)
                    .replace("__PACKAGE__", ProjectShims.packageLine(pkg));
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }
}
