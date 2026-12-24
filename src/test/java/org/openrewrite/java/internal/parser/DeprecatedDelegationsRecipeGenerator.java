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
package org.openrewrite.java.internal.parser;

import com.sun.source.util.JavacTask;
import org.openrewrite.ExecutionContext;
import org.openrewrite.InMemoryExecutionContext;
import org.openrewrite.Parser;
import org.openrewrite.SourceFile;
import org.openrewrite.config.Environment;
import org.openrewrite.config.YamlResourceLoader;
import org.openrewrite.internal.InMemoryLargeSourceSet;
import org.openrewrite.java.InlineMethodCalls;
import org.openrewrite.java.JavaIsoVisitor;
import org.openrewrite.java.JavaParser;
import org.openrewrite.java.MethodMatcher;
import org.openrewrite.java.recipes.DeprecatedMethodDelegations;
import org.openrewrite.java.recipes.FindDeprecatedMethodDelegations;
import org.openrewrite.java.tree.J;
import org.openrewrite.java.tree.JavaType;
import org.openrewrite.maven.MavenParser;
import org.openrewrite.maven.internal.MavenPomDownloader;
import org.openrewrite.maven.tree.*;
import org.openrewrite.semver.LatestRelease;

import javax.tools.*;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.Writer;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.IntStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

import static java.nio.charset.StandardCharsets.UTF_8;
import static java.util.stream.Collectors.joining;

/// Generates `InlineMethodCalls` recipes for libraries without `@InlineMe`, from the deprecated methods in their sources
/// that only delegate to their replacement.
///
/// Each step goes into a recipe for the first version from which every release has had the same delegation, as callers on
/// an older version might not have the replacement yet, or have one that behaves differently.
public class DeprecatedDelegationsRecipeGenerator {

    private static final String MAVEN_CENTRAL = "https://repo.maven.apache.org/maven2/";
    private static final Path DOWNLOADS = Path.of("build/inline-delegations");

    // The cast picks an overload of the same name, which is not worth the noise at every call site
    private static final Pattern CAST = Pattern.compile("\\([\\w.<>\\[\\]]+\\) \\w");

    public static void main(String[] args) throws IOException {
        if (args.length < 3) {
            System.err.println("Usage: DeprecatedDelegationsRecipeGenerator <groupId:artifactId:majorVersion> <recipeName> <outputFile>");
            System.exit(1);
        }
        String[] library = args[0].split(":");
        generate(new GroupArtifact(library[0], library[1]), library[2], args[1], Path.of(args[2]));
    }

    static void generate(GroupArtifact library, String majorVersion, String recipeName, Path outputFile) throws IOException {
        List<String> versions = releases(library, majorVersion);
        Release latest = Release.download(library, versions.getFirst());
        Map<String, Step> steps = latest.findSteps();
        steps.values().removeIf(step -> CAST.matcher(step.replacement).find());
        steps.keySet().removeAll(latest.findUnusable(steps.values()));
        if (steps.isEmpty()) {
            throw new IllegalStateException("No deprecated methods that delegate to their replacement found for " + library);
        }

        Map<Step, String> since = new HashMap<>();
        Set<Step> remaining = new HashSet<>(steps.values());
        for (String version : versions) {
            if (!version.equals(latest.version)) {
                remaining.retainAll(Release.download(library, version).findSteps().values());
            }
            remaining.forEach(step -> since.put(step, version));
            if (remaining.isEmpty()) {
                break;
            }
        }

        SortedMap<String, List<Step>> stepsByVersion = new TreeMap<>(new LatestRelease(null));
        steps.values().stream()
                .sorted(Comparator.comparing(Step::methodPattern))
                .forEach(step -> stepsByVersion.computeIfAbsent(since.get(step), v -> new ArrayList<>()).add(step));
        Files.createDirectories(outputFile.toAbsolutePath().getParent());
        Files.writeString(outputFile, yaml(library, majorVersion, latest.version, recipeName, stepsByVersion));
        IO.println("Generated " + steps.size() + " inline recipes to " + outputFile);
    }

    /// Newest first.
    private static List<String> releases(GroupArtifact library, String majorVersion) {
        try {
            return new MavenPomDownloader(new InMemoryExecutionContext())
                    .downloadMetadata(library, null, List.of(MavenRepository.MAVEN_CENTRAL))
                    .getVersioning().getVersions().stream()
                    .filter(version -> version.matches(Pattern.quote(majorVersion) + "(\\.\\d+)+"))
                    .sorted(new LatestRelease(null).reversed())
                    .toList();
        } catch (Exception e) {
            throw new IllegalStateException("No releases found for " + library, e);
        }
    }

    private static String yaml(GroupArtifact library, String majorVersion, String latestVersion, String recipeName,
                               SortedMap<String, List<Step>> stepsByVersion) {
        String artifactId = library.getArtifactId();
        StringBuilder yaml = new StringBuilder("""
                #
                # Recipes generated for deprecated methods in `%s:%s:%s` that only delegate to their replacement
                # by `DeprecatedDelegationsRecipeGenerator` in https://github.com/openrewrite/rewrite-third-party
                #

                type: specs.openrewrite.org/v1beta/recipe
                name: %s
                displayName: Inline deprecated `%s` methods
                description: >-
                  Automatically generated recipes to replace calls to deprecated methods that only delegate to their replacement,
                  where the version in use has that replacement.
                recipeList:
                """.formatted(library.getGroupId(), artifactId, latestVersion, recipeName, artifactId));
        stepsByVersion.keySet().forEach(version ->
                yaml.append("  - ").append(versioned(recipeName, version)).append('\n'));
        stepsByVersion.forEach((version, steps) -> {
            yaml.append("""

                    ---
                    type: specs.openrewrite.org/v1beta/recipe
                    name: %s
                    displayName: Inline deprecated `%s` methods from %s
                    description: >-
                      Automatically generated recipes to replace calls to deprecated methods that only delegate to their replacement,
                      for version %s and later.
                    preconditions:
                      - org.openrewrite.java.dependencies.search.ModuleHasDependency:
                          groupIdPattern: %s
                          artifactIdPattern: %s
                          version: '[%s,)'
                    recipeList:
                    """.formatted(versioned(recipeName, version), artifactId, version, version,
                    library.getGroupId(), artifactId, version));
            for (Step step : steps) {
                InlineMethodCallsRecipeGenerator.appendStep(yaml, step.methodPattern, step.replacement, step.imports,
                        List.of(), artifactId + "-" + majorVersion);
            }
        });
        return yaml.toString();
    }

    private static String versioned(String recipeName, String version) {
        return recipeName + "_" + version.replaceFirst("^(\\d+\\.\\d+)\\.0$", "$1").replace('.', '_');
    }

    private record Step(String methodPattern, String replacement, List<String> imports, List<String> parameterNames) {

        /// Names the class of each static member, rather than statically importing it, as members of different classes
        /// can have the same name.
        static Step of(String recipeYaml, List<String> parameterNames) {
            String recipe = """
                    type: specs.openrewrite.org/v1beta/recipe
                    name: generated.Step
                    displayName: Step
                    description: Step.
                    recipeList:
                    """ + recipeYaml;
            InlineMethodCalls step = (InlineMethodCalls) Environment.builder()
                    .load(new YamlResourceLoader(new ByteArrayInputStream(recipe.getBytes(UTF_8)), URI.create("step.yml"), new Properties()))
                    .build()
                    .activateRecipes("generated.Step")
                    .getRecipeList().getFirst();
            String replacement = step.getReplacement();
            SortedSet<String> imports = new TreeSet<>(Objects.requireNonNullElse(step.getImports(), Set.of()));
            for (String staticImport : Objects.requireNonNullElse(step.getStaticImports(), Set.<String>of())) {
                String type = staticImport.substring(0, staticImport.lastIndexOf('.'));
                String member = staticImport.substring(type.length() + 1);
                replacement = replacement.replaceAll("(?<![\\w.])" + Pattern.quote(member) + "\\b",
                        Matcher.quoteReplacement(type.substring(type.lastIndexOf('.') + 1) + "." + member));
                imports.add(type);
            }
            return new Step(step.getMethodPattern(), replacement, List.copyOf(imports), parameterNames);
        }

        private List<String> parameterTypes() {
            String types = methodPattern.substring(methodPattern.indexOf('(') + 1, methodPattern.length() - 1);
            return types.isEmpty() ? List.of() : List.of(types.split(", "));
        }

        /// A class outside the library that holds the replacement as a caller would have it.
        JavaFileObject caller(String className) {
            String declaringType = methodPattern.substring(0, methodPattern.indexOf(' ')).replace('$', '.');
            List<String> types = parameterTypes();
            String parameters = IntStream.range(0, types.size())
                    .mapToObj(i -> ", " + types.get(i).replace('$', '.').replace("*", "Object") + " " + parameterNames.get(i))
                    .collect(joining());
            boolean qualified = replacement.startsWith("new ") || imports.stream()
                    .anyMatch(type -> replacement.startsWith(type.substring(type.lastIndexOf('.') + 1) + "."));
            String call = methodPattern.contains("<constructor>") ?
                    replacement.replaceFirst("^this", "new " + declaringType) :
                    qualified ? replacement : "receiver." + replacement.replaceFirst("^this\\.", "");
            String source = imports.stream().map(type -> "import " + type + ";\n").collect(joining()) +
                    "class " + className + " {\n" +
                    "  void call(" + declaringType + " receiver" + parameters + ") throws Throwable {\n" +
                    "    " + call + ";\n" +
                    "  }\n" +
                    "}\n";
            return new SimpleJavaFileObject(URI.create("string:///" + className + ".java"), JavaFileObject.Kind.SOURCE) {
                @Override
                public CharSequence getCharContent(boolean ignoreEncodingErrors) {
                    return source;
                }
            };
        }
    }

    private record Release(String version, SourceFile pom, Path sources, List<Path> classpath) {

        static Release download(GroupArtifact library, String version) throws IOException {
            SourceFile pom = MavenParser.builder().build()
                    .parseInputs(List.of(Parser.Input.fromFile(downloadFile(library, version, ".pom"))), null, new InMemoryExecutionContext())
                    .findFirst()
                    .orElseThrow()
                    .withSourcePath(Path.of("pom.xml"));
            List<Path> classpath = new ArrayList<>();
            classpath.add(downloadFile(library, version, ".jar"));
            List<ResolvedDependency> dependencies = pom.getMarkers().findFirst(MavenResolutionResult.class)
                    .map(result -> result.getDependencies().get(Scope.Provided))
                    .orElse(List.of());
            for (ResolvedDependency dependency : dependencies) {
                classpath.add(downloadFile(new GroupArtifact(dependency.getGroupId(), dependency.getArtifactId()), dependency.getVersion(), ".jar"));
            }
            return new Release(version, pom, downloadFile(library, version, "-sources.jar"), classpath);
        }

        private static Path downloadFile(GroupArtifact artifact, String version, String suffix) throws IOException {
            String name = artifact.getArtifactId() + "-" + version + suffix;
            Path file = DOWNLOADS.resolve(name);
            if (!Files.exists(file)) {
                Files.createDirectories(DOWNLOADS);
                URI uri = URI.create(MAVEN_CENTRAL + artifact.getGroupId().replace('.', '/') + "/" + artifact.getArtifactId() + "/" + version + "/" + name);
                Path partial = Files.createTempFile(DOWNLOADS, name, null);
                try (InputStream is = uri.toURL().openStream()) {
                    Files.write(partial, is.readAllBytes());
                }
                Files.move(partial, file);
            }
            return file;
        }

        Map<String, Step> findSteps() throws IOException {
            ExecutionContext ctx = new InMemoryExecutionContext();
            List<SourceFile> sourceFiles = new ArrayList<>(JavaParser.fromJavaVersion().classpath(classpath).build()
                    .parseInputs(readSources(), null, ctx)
                    .toList());
            Map<String, List<String>> parameterNames = new HashMap<>();
            for (SourceFile sourceFile : sourceFiles) {
                new JavaIsoVisitor<Integer>() {
                    @Override
                    public J.MethodDeclaration visitMethodDeclaration(J.MethodDeclaration method, Integer p) {
                        JavaType.Method type = method.getMethodType();
                        if (type != null) {
                            parameterNames.put(MethodMatcher.methodPattern(type), type.getParameterNames());
                        }
                        return super.visitMethodDeclaration(method, p);
                    }
                }.visit(sourceFile, 0);
            }
            sourceFiles.add(pom);

            Map<String, Step> steps = new TreeMap<>();
            for (DeprecatedMethodDelegations.Row row : new FindDeprecatedMethodDelegations()
                    .run(new InMemoryLargeSourceSet(sourceFiles), ctx, 1, 1)
                    .<DeprecatedMethodDelegations.Row>getDataTableRows(DeprecatedMethodDelegations.class)) {
                Step step = Step.of(row.getRecipeYaml(), parameterNames.get(row.getMethodPattern()));
                steps.put(step.methodPattern, step);
            }
            return steps;
        }

        private List<Parser.Input> readSources() throws IOException {
            List<Parser.Input> inputs = new ArrayList<>();
            try (ZipFile zip = new ZipFile(sources.toFile())) {
                for (ZipEntry entry : Collections.list(zip.entries())) {
                    if (entry.getName().endsWith(".java") && !entry.getName().endsWith("-info.java")) {
                        byte[] source = zip.getInputStream(entry).readAllBytes();
                        inputs.add(new Parser.Input(Path.of(entry.getName()), () -> new ByteArrayInputStream(source)));
                    }
                }
            }
            return inputs;
        }

        /// The method patterns of steps whose replacement does not compile for callers, or is deprecated as well.
        Set<String> findUnusable(Collection<Step> steps) throws IOException {
            Map<String, String> methodPatterns = new HashMap<>();
            List<JavaFileObject> callers = new ArrayList<>();
            Set<String> unusable = new TreeSet<>();
            for (Step step : steps) {
                if (step.parameterTypes().size() != step.parameterNames.size()) {
                    IO.println("Left out " + step.methodPattern + ": does not have a type for each of " + step.parameterNames);
                    unusable.add(step.methodPattern);
                    continue;
                }
                String className = "Caller" + callers.size();
                JavaFileObject caller = step.caller(className);
                callers.add(caller);
                methodPatterns.put(caller.getName(), step.methodPattern);
            }

            JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
            DiagnosticCollector<JavaFileObject> diagnostics = new DiagnosticCollector<>();
            try (StandardJavaFileManager fileManager = compiler.getStandardFileManager(diagnostics, null, UTF_8)) {
                fileManager.setLocationFromPaths(StandardLocation.CLASS_PATH, classpath);
                ((JavacTask) compiler.getTask(Writer.nullWriter(), fileManager, diagnostics, List.of(
                        "-proc:none", "-Xlint:deprecation,removal", "-Xmaxerrs", "0", "-Xmaxwarns", "0", "-XDshould-stop.ifError=FLOW"
                ), null, callers)).analyze();
            }
            for (Diagnostic<? extends JavaFileObject> diagnostic : diagnostics.getDiagnostics()) {
                if (diagnostic.getSource() != null && diagnostic.getKind() != Diagnostic.Kind.NOTE) {
                    String methodPattern = methodPatterns.get(diagnostic.getSource().getName());
                    if (unusable.add(methodPattern)) {
                        IO.println("Left out " + methodPattern + ": " + diagnostic.getMessage(Locale.ROOT).lines().findFirst().orElse(""));
                    }
                }
            }
            return unusable;
        }
    }
}
