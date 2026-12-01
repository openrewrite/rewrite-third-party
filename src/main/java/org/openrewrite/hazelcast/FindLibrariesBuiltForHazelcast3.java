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
import org.openrewrite.hazelcast.table.LibrariesBuiltForHazelcast3;
import org.openrewrite.marker.SearchResult;

import java.util.Collection;
import java.util.HashSet;
import java.util.Set;
import java.util.stream.Collectors;

public class FindLibrariesBuiltForHazelcast3 extends ScanningRecipe<Set<String>> {

    transient LibrariesBuiltForHazelcast3 libraries = new LibrariesBuiltForHazelcast3(this);

    @Getter
    final String displayName = "Find libraries built for Hazelcast 3";

    @Getter
    final String description = "Marks the build file of a Maven or Gradle module that resolves a library built for Hazelcast 3, " +
            "one that depends on the Hazelcast 3 member, client or all-in-one jar and that the migration doesn't " +
            "upgrade, such as Vert.x 3's `vertx-hazelcast`, Spring Session before 2.4 or OrientDB. Its code may " +
            "compile against Hazelcast 5 and still fail at runtime, when the library calls a Hazelcast 3 method " +
            "that is gone. Upgrade the library to a release built for Hazelcast 4 or later first.";

    /**
     * The repository's own modules, which can depend on one another.
     */
    @Override
    public Set<String> getInitialValue(ExecutionContext ctx) {
        return new HashSet<>();
    }

    @Override
    public TreeVisitor<?, ExecutionContext> getScanner(Set<String> projects) {
        return new TreeVisitor<Tree, ExecutionContext>() {
            @Override
            public @Nullable Tree visit(@Nullable Tree tree, ExecutionContext ctx) {
                String project = tree == null ? null : Hazelcast3Libraries.project(tree);
                if (project != null) {
                    projects.add(project);
                }
                return tree;
            }
        };
    }

    @Override
    public TreeVisitor<?, ExecutionContext> getVisitor(Set<String> projects) {
        return new TreeVisitor<Tree, ExecutionContext>() {
            @Override
            public @Nullable Tree visit(@Nullable Tree tree, ExecutionContext ctx) {
                if (!(tree instanceof SourceFile)) {
                    return tree;
                }
                Collection<Hazelcast3Libraries.Library> found = Hazelcast3Libraries.find(tree, projects, ctx);
                if (found.isEmpty()) {
                    return tree;
                }
                SourceFile sourceFile = (SourceFile) tree;
                for (Hazelcast3Libraries.Library library : found) {
                    libraries.insertRow(ctx, new LibrariesBuiltForHazelcast3.Row(sourceFile.getSourcePath().toString(),
                            library.getGroupId() + ":" + library.getArtifactId() + ":" + library.getVersion(),
                            library.getHazelcastVersion()));
                }
                return SearchResult.found(sourceFile, "Built for Hazelcast 3, so this repository stays on it: " +
                        found.stream().map(Hazelcast3Libraries.Library::toString).collect(Collectors.joining(", ")));
            }
        };
    }
}
