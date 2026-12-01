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

import lombok.Getter;
import org.jspecify.annotations.Nullable;
import org.openrewrite.ExecutionContext;
import org.openrewrite.ScanningRecipe;
import org.openrewrite.SourceFile;
import org.openrewrite.Tree;
import org.openrewrite.TreeVisitor;
import org.openrewrite.gradle.marker.GradleDependencyConfiguration;
import org.openrewrite.gradle.marker.GradleProject;
import org.openrewrite.marker.SearchResult;
import org.openrewrite.maven.tree.Dependency;
import org.openrewrite.maven.tree.MavenResolutionResult;
import org.openrewrite.maven.tree.ResolvedPom;

import java.util.*;

public class RepositoryDeclaresHazelcast extends ScanningRecipe<RepositoryDeclaresHazelcast.Accumulator> {

    private static final String GROUP_ID = "com.hazelcast";

    @Getter
    final String displayName = "Repository declares a Hazelcast dependency and no library built for Hazelcast 3";

    @Getter
    final String description = "Marks every file of a repository where a Maven or Gradle module declares a dependency of the " +
            "`com.hazelcast` group itself, or that has no Maven or Gradle build at all. A repository that only " +
            "gets Hazelcast through another library, such as Spring Session, OrientDB or WSO2 Carbon, runs the " +
            "Hazelcast version that library was built for, and is left to be upgraded with it. So is a repository " +
            "that declares Hazelcast, but also resolves a library built for Hazelcast 3 that the migration doesn't " +
            "upgrade, which `FindLibrariesBuiltForHazelcast3` marks.";

    public static class Accumulator {
        boolean build;
        boolean declares;
        final Set<String> projects = new HashSet<>();
        final List<Hazelcast3Libraries.Library> hazelcast3Libraries = new ArrayList<>();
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
                if (!(tree instanceof SourceFile)) {
                    return tree;
                }
                String project = Hazelcast3Libraries.project(tree);
                if (project != null) {
                    acc.projects.add(project);
                    acc.hazelcast3Libraries.addAll(Hazelcast3Libraries.find(tree, Collections.emptySet(), ctx));
                }
                Optional<MavenResolutionResult> maven = tree.getMarkers().findFirst(MavenResolutionResult.class);
                if (maven.isPresent()) {
                    acc.build = true;
                    ResolvedPom pom = maven.get().getPom();
                    for (Dependency dependency : pom.getRequestedDependencies()) {
                        if (GROUP_ID.equals(pom.getValue(dependency.getGroupId()))) {
                            acc.declares = true;
                        }
                    }
                }
                Optional<GradleProject> gradle = tree.getMarkers().findFirst(GradleProject.class);
                if (gradle.isPresent()) {
                    acc.build = true;
                    for (GradleDependencyConfiguration configuration : gradle.get().getConfigurations()) {
                        for (Dependency dependency : configuration.getRequested()) {
                            if (GROUP_ID.equals(dependency.getGroupId())) {
                                acc.declares = true;
                            }
                        }
                    }
                }
                return tree;
            }
        };
    }

    private static boolean hazelcast3Library(Accumulator acc) {
        for (Hazelcast3Libraries.Library library : acc.hazelcast3Libraries) {
            if (!acc.projects.contains(library.groupArtifact())) {
                return true;
            }
        }
        return false;
    }

    @Override
    public TreeVisitor<?, ExecutionContext> getVisitor(Accumulator acc) {
        return new TreeVisitor<Tree, ExecutionContext>() {
            @Override
            public @Nullable Tree visit(@Nullable Tree tree, ExecutionContext ctx) {
                if (tree instanceof SourceFile && (acc.declares || !acc.build) && !hazelcast3Library(acc)) {
                    return SearchResult.found(tree);
                }
                return tree;
            }
        };
    }
}
