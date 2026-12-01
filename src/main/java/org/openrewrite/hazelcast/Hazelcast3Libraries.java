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

import lombok.Value;
import org.jspecify.annotations.Nullable;
import org.openrewrite.ExecutionContext;
import org.openrewrite.Tree;
import org.openrewrite.gradle.marker.GradleDependencyConfiguration;
import org.openrewrite.gradle.marker.GradleProject;
import org.openrewrite.maven.MavenDownloadingException;
import org.openrewrite.maven.internal.MavenPomDownloader;
import org.openrewrite.maven.tree.*;

import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static java.util.Arrays.asList;
import static java.util.Collections.emptyList;

/**
 * The libraries a Maven or Gradle module resolves that were built for Hazelcast 3: they depend on the Hazelcast 3
 * member, client or all-in-one jar, and the migration doesn't upgrade them. Moving such a module to Hazelcast 5 can
 * compile and still fail at runtime, when the library calls a Hazelcast 3 method that is gone, such as
 * {@code HazelcastInstance.getMap(String)} returning {@code com.hazelcast.core.IMap}.
 */
final class Hazelcast3Libraries {

    private static final String GROUP_ID = "com.hazelcast";

    private static final Set<String> CORE = new HashSet<>(asList("hazelcast", "hazelcast-client", "hazelcast-all"));

    /**
     * What {@code UpgradeHazelcastDependencies} moves to releases built for Hazelcast 4 or 5.
     */
    private static final Set<String> UPGRADED = new HashSet<>(asList("hazelcast", "hazelcast-client", "hazelcast-all",
            "hazelcast-spring", "hazelcast-wm", "hazelcast-hibernate52", "hazelcast-hibernate53"));

    private static final Pattern MAJOR_MINOR = Pattern.compile("^(\\d+)\\.(\\d+)");

    private static final Pattern HAZELCAST_3 = Pattern.compile("^\\[?3\\.");

    private Hazelcast3Libraries() {
    }

    @Value
    static class Library {
        String groupId;
        String artifactId;
        String version;
        String hazelcastVersion;

        String groupArtifact() {
            return groupId + ":" + artifactId;
        }

        @Override
        public String toString() {
            return groupId + ":" + artifactId + ":" + version + " (Hazelcast " + hazelcastVersion + ")";
        }
    }

    /**
     * The {@code groupId:artifactId} the Maven or Gradle module of a build file publishes, which another module of
     * the same repository can depend on without it being a library.
     */
    static @Nullable String project(Tree tree) {
        Optional<MavenResolutionResult> maven = tree.getMarkers().findFirst(MavenResolutionResult.class);
        if (maven.isPresent()) {
            return maven.get().getPom().getGroupId() + ":" + maven.get().getPom().getArtifactId();
        }
        Optional<GradleProject> gradle = tree.getMarkers().findFirst(GradleProject.class);
        return gradle.map(project -> project.getGroup() + ":" + project.getName()).orElse(null);
    }

    /**
     * The libraries built for Hazelcast 3 that the module of a build file resolves, apart from the repository's
     * own modules, which {@link #project(Tree)} names.
     */
    static Collection<Library> find(Tree tree, Set<String> projects, ExecutionContext ctx) {
        Collection<Library> libraries = find(tree, ctx);
        libraries.removeIf(library -> projects.contains(library.groupArtifact()));
        return libraries;
    }

    private static Collection<Library> find(Tree tree, ExecutionContext ctx) {
        Map<String, Library> found = new TreeMap<>();
        Set<ResolvedGroupArtifactVersion> seen = new HashSet<>();
        Optional<MavenResolutionResult> maven = tree.getMarkers().findFirst(MavenResolutionResult.class);
        if (maven.isPresent()) {
            for (List<ResolvedDependency> dependencies : maven.get().getDependencies().values()) {
                find(dependencies, seen, found);
            }
            if (resolvesHazelcast3(maven.get())) {
                findInPoms(maven.get(), seen, found, ctx);
            }
        }
        Optional<GradleProject> gradle = tree.getMarkers().findFirst(GradleProject.class);
        if (gradle.isPresent()) {
            for (GradleDependencyConfiguration configuration : gradle.get().getConfigurations()) {
                find(configuration.getDirectResolved(), seen, found);
            }
        }
        return new ArrayList<>(found.values());
    }

    private static void find(List<ResolvedDependency> dependencies, Set<ResolvedGroupArtifactVersion> seen,
                             Map<String, Library> found) {
        for (ResolvedDependency dependency : dependencies) {
            if (!seen.add(dependency.getGav())) {
                continue;
            }
            if (!upgraded(dependency) && !runsOnHazelcast4(dependency)) {
                for (ResolvedDependency hazelcast : dependency.getDependencies()) {
                    if (GROUP_ID.equals(hazelcast.getGroupId()) && CORE.contains(hazelcast.getArtifactId())) {
                        String version = requestedVersion(hazelcast);
                        if (HAZELCAST_3.matcher(version).find()) {
                            Library library = new Library(dependency.getGroupId(), dependency.getArtifactId(),
                                    dependency.getVersion(), version);
                            found.put(library.toString(), library);
                        }
                    }
                }
            }
            find(dependency.getDependencies(), seen, found);
        }
    }

    /**
     * Maven resolves each artifact once, at the depth nearest the module, so where the module declares Hazelcast
     * itself, a library's own dependency on it isn't in the resolved graph. The library's POM still has it.
     */
    private static void findInPoms(MavenResolutionResult maven, Set<ResolvedGroupArtifactVersion> dependencies,
                                   Map<String, Library> found, ExecutionContext ctx) {
        MavenPomDownloader downloader = new MavenPomDownloader(maven.getProjectPoms(), ctx);
        for (ResolvedGroupArtifactVersion gav : dependencies) {
            if (GROUP_ID.equals(gav.getGroupId()) && UPGRADED.contains(gav.getArtifactId()) ||
                runsOnHazelcast4(gav.getGroupId(), gav.getArtifactId(), gav.getVersion())) {
                continue;
            }
            try {
                // The downloader reads POMs through the execution context's POM cache
                ResolvedPom pom = downloader.download(gav.asGroupArtifactVersion(), null, maven.getPom(),
                        maven.getPom().getRepositories()).resolve(emptyList(), downloader, ctx);
                for (Dependency dependency : pom.getRequestedDependencies()) {
                    String groupId = pom.getValue(dependency.getGroupId());
                    String artifactId = pom.getValue(dependency.getArtifactId());
                    Scope scope = Scope.fromName(pom.getValue(dependency.getScope()));
                    if (!GROUP_ID.equals(groupId) || artifactId == null || !CORE.contains(artifactId) ||
                        "true".equals(pom.getValue(dependency.getOptional())) ||
                        scope != Scope.Compile && scope != Scope.Runtime) {
                        continue;
                    }
                    String version = dependency.getVersion() == null ?
                            pom.getManagedVersion(groupId, artifactId, dependency.getType(), dependency.getClassifier()) :
                            pom.getValue(dependency.getVersion());
                    if (version != null && HAZELCAST_3.matcher(version).find()) {
                        Library library = new Library(gav.getGroupId(), gav.getArtifactId(), gav.getVersion(), version);
                        found.put(library.toString(), library);
                    }
                }
            } catch (MavenDownloadingException | RuntimeException e) {
                // Without its POM, whether the library was built for Hazelcast 3 can't be told
            }
        }
    }

    private static boolean resolvesHazelcast3(MavenResolutionResult maven) {
        for (List<ResolvedDependency> dependencies : maven.getDependencies().values()) {
            for (ResolvedDependency dependency : dependencies) {
                if (GROUP_ID.equals(dependency.getGroupId()) && CORE.contains(dependency.getArtifactId()) &&
                    HAZELCAST_3.matcher(dependency.getVersion()).find()) {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean upgraded(ResolvedDependency dependency) {
        return GROUP_ID.equals(dependency.getGroupId()) && UPGRADED.contains(dependency.getArtifactId());
    }

    /**
     * Libraries that depend on Hazelcast 3 but run on Hazelcast 4 and 5 too, such as Spring Session from 2.4 on,
     * with its {@code Hazelcast4IndexedSessionRepository}.
     */
    private static boolean runsOnHazelcast4(ResolvedDependency dependency) {
        return runsOnHazelcast4(dependency.getGroupId(), dependency.getArtifactId(), dependency.getVersion());
    }

    private static boolean runsOnHazelcast4(@Nullable String groupId, String artifactId, String version) {
        return "org.springframework.session".equals(groupId) && "spring-session-hazelcast".equals(artifactId) &&
               atLeast(version, 2, 4);
    }

    /**
     * The version the library asks for, rather than the one its module resolved, which the module's own
     * Hazelcast dependency can decide.
     */
    private static String requestedVersion(ResolvedDependency hazelcast) {
        @Nullable String requested = hazelcast.getRequested().getVersion();
        return requested == null || requested.contains("${") ? hazelcast.getVersion() : requested;
    }

    private static boolean atLeast(String version, int major, int minor) {
        Matcher matcher = MAJOR_MINOR.matcher(version);
        if (!matcher.find()) {
            return false;
        }
        int actualMajor = Integer.parseInt(matcher.group(1));
        return actualMajor > major || actualMajor == major && Integer.parseInt(matcher.group(2)) >= minor;
    }
}
