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
import org.openrewrite.ExecutionContext;
import org.openrewrite.ScanningRecipe;
import org.openrewrite.TreeVisitor;
import org.openrewrite.maven.MavenIsoVisitor;
import org.openrewrite.maven.tree.ResolvedDependency;
import org.openrewrite.maven.tree.ResolvedManagedDependency;
import org.openrewrite.xml.tree.Content;
import org.openrewrite.xml.tree.Xml;

import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class UpgradeHazelcastWm extends ScanningRecipe<UpgradeHazelcastWm.Accumulator> {

    private static final String GROUP_ID = "com.hazelcast";
    private static final String ARTIFACT_ID = "hazelcast-wm";
    private static final String VERSION = "4.0";
    private static final Pattern PROPERTY = Pattern.compile("^\\$\\{([^}]+)}$");
    private static final Pattern REFERENCE = Pattern.compile("\\$\\{([^}]+)}");
    private static final Pattern MAJOR = Pattern.compile("^(\\d+)\\.");

    @Getter
    final String displayName = "Upgrade `hazelcast-wm` to 4.0 in Maven";

    @Getter
    final String description = "`hazelcast-wm` 4.0 is the last release for `javax.servlet`, and runs on Hazelcast 4 and 5. Until then its " +
            "versions followed Hazelcast's, so a POM can set both with one property. Where `hazelcast-wm` shares " +
            "its version property with anything else, it gets a version of its own, so that the property can move " +
            "to Hazelcast 5. A property only `hazelcast-wm` uses is upgraded, as is a literal version, and a version " +
            "managed outside the project is overridden.";

    public static class Accumulator {
        final Map<String, Integer> references = new HashMap<>();
        final Map<String, Integer> wmReferences = new HashMap<>();
        final Set<String> sharedByManagement = new HashSet<>();
        boolean managedInProject;
    }

    @Override
    public Accumulator getInitialValue(ExecutionContext ctx) {
        return new Accumulator();
    }

    @Override
    public TreeVisitor<?, ExecutionContext> getScanner(Accumulator acc) {
        return new MavenIsoVisitor<ExecutionContext>() {
            @Override
            public Xml.Document visitDocument(Xml.Document document, ExecutionContext ctx) {
                Matcher references = REFERENCE.matcher(document.printAll());
                while (references.find()) {
                    acc.references.merge(references.group(1), 1, Integer::sum);
                }
                for (ResolvedManagedDependency managed : getResolutionResult().getPom().getDependencyManagement()) {
                    String version = managed.getRequested().getVersion();
                    Matcher property = version == null ? null : PROPERTY.matcher(version.trim());
                    if (property != null && property.matches() && !ARTIFACT_ID.equals(managed.getArtifactId())) {
                        acc.sharedByManagement.add(property.group(1));
                    }
                }
                return super.visitDocument(document, ctx);
            }

            @Override
            public Xml.Tag visitTag(Xml.Tag tag, ExecutionContext ctx) {
                if (isWm(tag)) {
                    if (isManagedDependencyTag(GROUP_ID, ARTIFACT_ID)) {
                        acc.managedInProject = true;
                    }
                    Matcher property = PROPERTY.matcher(tag.getChildValue("version").orElse("").trim());
                    if (property.matches()) {
                        acc.wmReferences.merge(property.group(1), 1, Integer::sum);
                    }
                }
                return super.visitTag(tag, ctx);
            }
        };
    }

    @Override
    public TreeVisitor<?, ExecutionContext> getVisitor(Accumulator acc) {
        return new MavenIsoVisitor<ExecutionContext>() {
            @Override
            public Xml.Tag visitTag(Xml.Tag tag, ExecutionContext ctx) {
                Xml.Tag t = super.visitTag(tag, ctx);
                if (isPropertyTag() && dedicated(t.getName()) && olderThan4(t.getValue().orElse(""))) {
                    maybeUpdateModel();
                    return t.withValue(VERSION);
                }
                if (!isWm(t) || !isDependencyTag(GROUP_ID, ARTIFACT_ID) && !isManagedDependencyTag(GROUP_ID, ARTIFACT_ID)) {
                    return t;
                }
                Optional<String> version = t.getChildValue("version");
                if (version.isPresent()) {
                    Matcher property = PROPERTY.matcher(version.get().trim());
                    if (property.matches() && dedicated(property.group(1))) {
                        return t;
                    }
                    String resolved = getResolutionResult().getPom().getValue(version.get().trim());
                    if (resolved != null && olderThan4(resolved)) {
                        maybeUpdateModel();
                        return t.withChildValue("version", VERSION);
                    }
                    return t;
                }
                ResolvedDependency dependency = findDependency(t);
                if (acc.managedInProject || dependency == null || !olderThan4(dependency.getVersion())) {
                    return t;
                }
                // Managed outside the project, such as by a BOM
                maybeUpdateModel();
                return withVersion(t);
            }

            private boolean dedicated(String property) {
                Xml.Document document = getCursor().firstEnclosing(Xml.Document.class);
                Xml.Tag root = document == null ? null : document.getRoot();
                Optional<Xml.Tag> properties = root == null ? Optional.empty() : root.getChild("properties");
                return properties.isPresent() && properties.get().getChild(property).isPresent() &&
                       acc.wmReferences.getOrDefault(property, 0).equals(acc.references.get(property)) &&
                       !acc.sharedByManagement.contains(property);
            }
        };
    }

    private static boolean isWm(Xml.Tag tag) {
        return "dependency".equals(tag.getName()) &&
               GROUP_ID.equals(tag.getChildValue("groupId").map(String::trim).orElse(null)) &&
               ARTIFACT_ID.equals(tag.getChildValue("artifactId").map(String::trim).orElse(null));
    }

    private static boolean olderThan4(String version) {
        Matcher major = MAJOR.matcher(version.trim());
        return major.find() && Integer.parseInt(major.group(1)) < 4;
    }

    private static Xml.Tag withVersion(Xml.Tag dependency) {
        @SuppressWarnings("unchecked")
        List<Content> content = dependency.getContent() == null ? Collections.emptyList() : (List<Content>) dependency.getContent();
        List<Content> withVersion = new ArrayList<>();
        for (Content c : content) {
            withVersion.add(c);
            if (c instanceof Xml.Tag && "artifactId".equals(((Xml.Tag) c).getName())) {
                withVersion.add(Xml.Tag.build("<version>" + VERSION + "</version>").withPrefix(c.getPrefix()));
            }
        }
        return dependency.withContent(withVersion);
    }
}
