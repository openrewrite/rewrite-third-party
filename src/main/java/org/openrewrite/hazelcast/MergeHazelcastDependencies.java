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
import org.openrewrite.Recipe;
import org.openrewrite.TreeVisitor;
import org.openrewrite.maven.MavenIsoVisitor;
import org.openrewrite.xml.tree.Content;
import org.openrewrite.xml.tree.Xml;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

public class MergeHazelcastDependencies extends Recipe {

    private static final Set<String> HAZELCAST_3_JARS = new HashSet<>(Arrays.asList("hazelcast", "hazelcast-client", "hazelcast-all"));

    @Getter
    final String displayName = "Merge the Hazelcast jars of a Maven `<dependencies>` block";

    @Getter
    final String description = "Hazelcast 4.0 folded the client and the all-in-one jar into the member jar, `hazelcast`. Where a " +
            "`<dependencies>` block declares `hazelcast` along with `hazelcast-client` or `hazelcast-all`, or declares " +
            "`hazelcast` twice, this keeps one `hazelcast` dependency with the widest scope of them. It keeps one whose " +
            "version is managed or set by a property, so that the version stays where the POM keeps it.";

    @Override
    public TreeVisitor<?, ExecutionContext> getVisitor() {
        return new MavenIsoVisitor<ExecutionContext>() {
            @Override
            public Xml.Tag visitTag(Xml.Tag tag, ExecutionContext ctx) {
                Xml.Tag t = super.visitTag(tag, ctx);
                Object parent = getCursor().getParentTreeCursor().getValue();
                if (!"dependencies".equals(t.getName()) || t.getContent() == null || !(parent instanceof Xml.Tag) ||
                    !Arrays.asList("project", "dependencyManagement", "profile").contains(((Xml.Tag) parent).getName())) {
                    return t;
                }
                List<Xml.Tag> jars = new ArrayList<>();
                for (Content content : t.getContent()) {
                    if (content instanceof Xml.Tag && isHazelcastJar((Xml.Tag) content)) {
                        jars.add((Xml.Tag) content);
                    }
                }
                Xml.Tag keep = null;
                for (Xml.Tag jar : jars) {
                    if ("hazelcast".equals(jar.getChildValue("artifactId").orElse(null)) &&
                        (keep == null || !versionStaysInPlace(keep) && versionStaysInPlace(jar))) {
                        keep = jar;
                    }
                }
                if (keep == null || jars.size() < 2) {
                    return t;
                }
                Xml.Tag kept = widenScope(keep, jars);
                List<Content> merged = new ArrayList<>();
                for (Content content : t.getContent()) {
                    if (content == keep) {
                        merged.add(kept);
                    } else if (!jars.contains(content)) {
                        merged.add(content);
                    }
                }
                if (kept.getChild("version").isPresent()) {
                    // A version managed by a parent can still name a jar the parent's own migration renamed, in a
                    // model of the parent from before that
                    maybeUpdateModel();
                }
                return t.withContent(merged);
            }
        };
    }

    private static boolean isHazelcastJar(Xml.Tag dependency) {
        return "dependency".equals(dependency.getName()) &&
               "com.hazelcast".equals(dependency.getChildValue("groupId").orElse(null)) &&
               HAZELCAST_3_JARS.contains(dependency.getChildValue("artifactId").orElse("")) &&
               "jar".equals(dependency.getChildValue("type").orElse("jar")) &&
               !dependency.getChild("classifier").isPresent() &&
               rank(dependency.getChildValue("scope").orElse("compile")) >= 0;
    }

    /**
     * Whether the version of this dependency is managed or set by a property, and so stays up to date where the POM
     * keeps it rather than in this dependency.
     */
    private static boolean versionStaysInPlace(Xml.Tag dependency) {
        Optional<String> version = dependency.getChildValue("version");
        return !version.isPresent() || version.get().trim().startsWith("${");
    }

    /**
     * @return the scope that puts the kept dependency on the classpaths of all those it replaces.
     */
    private static Xml.Tag widenScope(Xml.Tag keep, List<Xml.Tag> jars) {
        int widest = Integer.MAX_VALUE;
        boolean provided = false;
        boolean runtime = false;
        for (Xml.Tag jar : jars) {
            String scope = jar.getChildValue("scope").orElse("compile").trim();
            widest = Math.min(widest, rank(scope));
            provided |= "provided".equals(scope);
            runtime |= "runtime".equals(scope);
        }
        String scope = provided && runtime ? "compile" : SCOPES.get(widest);
        Xml.Tag kept = keep;
        if (!scope.equals(keep.getChildValue("scope").orElse("compile").trim())) {
            Optional<Xml.Tag> scopeTag = keep.getChild("scope");
            if ("compile".equals(scope)) {
                kept = removeChild(kept, scopeTag.orElse(null));
            } else if (scopeTag.isPresent()) {
                kept = kept.withChildValue("scope", scope);
            } else {
                List<Content> content = new ArrayList<>();
                if (kept.getContent() != null) {
                    content.addAll(kept.getContent());
                }
                content.add(Xml.Tag.build("<scope>" + scope + "</scope>").withPrefix(keep.getChildren().get(0).getPrefix()));
                kept = kept.withContent(content);
            }
        }
        boolean optional = true;
        for (Xml.Tag jar : jars) {
            optional &= "true".equals(jar.getChildValue("optional").orElse("false").trim());
        }
        return optional ? kept : removeChild(kept, kept.getChild("optional").orElse(null));
    }

    private static final List<String> SCOPES = Arrays.asList("compile", "provided", "runtime", "test");

    /**
     * @return how many classpaths a scope leaves a dependency off, or -1 for a scope this leaves alone.
     */
    private static int rank(String scope) {
        return SCOPES.indexOf(scope.trim());
    }

    private static Xml.Tag removeChild(Xml.Tag tag, Xml.@Nullable Tag child) {
        if (child == null || tag.getContent() == null) {
            return tag;
        }
        List<Content> content = new ArrayList<>(tag.getContent());
        content.remove(child);
        return tag.withContent(content);
    }
}
