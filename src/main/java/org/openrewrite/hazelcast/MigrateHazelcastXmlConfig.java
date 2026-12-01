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
import org.openrewrite.Recipe;
import org.openrewrite.TreeVisitor;
import org.openrewrite.internal.ListUtils;
import org.openrewrite.xml.XmlIsoVisitor;
import org.openrewrite.xml.tree.Content;
import org.openrewrite.xml.tree.Xml;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class MigrateHazelcastXmlConfig extends Recipe {

    private static final Pattern SCHEMA = Pattern.compile("hazelcast-(client-)?config-3\\.\\d+\\.xsd");

    private static final Map<String, String> SPLIT_BRAIN_PROTECTION = new HashMap<>();

    static {
        SPLIT_BRAIN_PROTECTION.put("quorum", "split-brain-protection");
        SPLIT_BRAIN_PROTECTION.put("quorum-size", "minimum-cluster-size");
        SPLIT_BRAIN_PROTECTION.put("quorum-type", "protect-on");
        SPLIT_BRAIN_PROTECTION.put("quorum-function-class-name", "function-class-name");
        SPLIT_BRAIN_PROTECTION.put("quorum-listeners", "listeners");
        SPLIT_BRAIN_PROTECTION.put("quorum-listener", "listener");
        SPLIT_BRAIN_PROTECTION.put("member-count-quorum", "member-count-split-brain-protection");
        SPLIT_BRAIN_PROTECTION.put("probabilistic-quorum", "probabilistic-split-brain-protection");
        SPLIT_BRAIN_PROTECTION.put("recently-active-quorum", "recently-active-split-brain-protection");
    }

    @Getter
    final String displayName = "Migrate Hazelcast XML configuration to Hazelcast 5";

    @Getter
    final String description = "Hazelcast 4.0 validates its XML configuration against a schema that no longer has some Hazelcast 3 " +
            "elements. In a `hazelcast` or `hazelcast-client` configuration file, this replaces `<group>` by " +
            "`<cluster-name>`, a map's `<max-size>` and `<eviction-policy>` by `<eviction>`, and its " +
            "`<optimize-queries>` by the `<cache-deserialized-values>` it stood for. It renames quorums to " +
            "split-brain protection, and the map merge policies that moved to `com.hazelcast.spi.merge`. A map whose " +
            "policy compares entries by their statistics gets `<per-entry-stats-enabled>`, since Hazelcast 3 always " +
            "kept them and Hazelcast 5 refuses the policy without them. It removes " +
            "a map's `<eviction-percentage>` and `<min-eviction-check-millis>`, `<management-center>`, whose URL " +
            "Hazelcast 4.0 no longer takes, `<jobtracker>`, since MapReduce is gone, `<services>` where it only " +
            "enables the default services, and the `<concurrency-level>` and `<replication-delay-millis>` of a " +
            "replicated map, which Hazelcast 3 had stopped using. Finally it points the schema location at the " +
            "Hazelcast 5 schema. Custom `<services>` are left for a person, since Hazelcast 4.0 has no " +
            "replacement for them.";

    @Override
    public TreeVisitor<?, ExecutionContext> getVisitor() {
        return new XmlIsoVisitor<ExecutionContext>() {
            @Override
            public Xml.Document visitDocument(Xml.Document document, ExecutionContext ctx) {
                // A JSP or an XML fragment can parse without a root
                Xml.Tag root = document.getRoot();
                if (root == null || !"hazelcast".equals(root.getName()) && !"hazelcast-client".equals(root.getName())) {
                    return document;
                }
                return super.visitDocument(document, ctx);
            }

            @Override
            public Xml.Attribute visitAttribute(Xml.Attribute attribute, ExecutionContext ctx) {
                Xml.Attribute a = super.visitAttribute(attribute, ctx);
                if (a.getKeyAsString().endsWith("schemaLocation")) {
                    String value = a.getValueAsString();
                    Matcher matcher = SCHEMA.matcher(value);
                    if (matcher.find()) {
                        String schema = matcher.group(1) == null ? "hazelcast-config-5.3.xsd" : "hazelcast-client-config-5.3.xsd";
                        return a.withValue(a.getValue().withValue(matcher.replaceAll(schema)));
                    }
                }
                return a;
            }

            @Override
            public Xml.Tag visitTag(Xml.Tag tag, ExecutionContext ctx) {
                Xml.Tag t = super.visitTag(tag, ctx);
                Xml.Tag parent = getCursor().getParentTreeCursor().getValue() instanceof Xml.Tag ?
                        getCursor().getParentTreeCursor().getValue() : null;
                boolean topLevel = parent != null && getCursor().getParentTreeCursor().getParentTreeCursor().getValue() instanceof Xml.Document;
                if ("hazelcast".equals(t.getName()) || "hazelcast-client".equals(t.getName())) {
                    return t.withContent(ListUtils.map(content(t), content -> {
                        if (!(content instanceof Xml.Tag)) {
                            return content;
                        }
                        Xml.Tag child = (Xml.Tag) content;
                        if ("group".equals(child.getName())) {
                            Optional<String> name = child.getChildValue("name");
                            return name.isPresent() ?
                                    Xml.Tag.build("<cluster-name>" + name.get() + "</cluster-name>").withPrefix(child.getPrefix()) :
                                    null;
                        }
                        if ("management-center".equals(child.getName()) || "jobtracker".equals(child.getName()) ||
                            "services".equals(child.getName()) && !child.getChild("service").isPresent()) {
                            return null;
                        }
                        if ("quorum".equals(child.getName())) {
                            return splitBrainProtection(child);
                        }
                        return child;
                    }));
                }
                if ("map".equals(t.getName()) && parent != null && "hazelcast".equals(parent.getName()) && topLevel) {
                    return enablePerEntryStats(migrateOptimizeQueries(migrateEviction(t)));
                }
                if ("replicatedmap".equals(t.getName()) && parent != null && "hazelcast".equals(parent.getName()) && topLevel) {
                    return t.withContent(ListUtils.map(content(t), content -> content instanceof Xml.Tag &&
                            ("concurrency-level".equals(((Xml.Tag) content).getName()) ||
                             "replication-delay-millis".equals(((Xml.Tag) content).getName())) ? null : content));
                }
                if ("quorum-ref".equals(t.getName())) {
                    return t.withName("split-brain-protection-ref");
                }
                if ("merge-policy".equals(t.getName()) && t.getValue().isPresent()) {
                    String replacement = MergePolicies.REPLACEMENTS.get(t.getValue().get().trim());
                    if (replacement != null) {
                        return t.withValue(replacement);
                    }
                }
                return t;
            }
        };
    }

    private static Xml.Tag migrateEviction(Xml.Tag map) {
        Optional<Xml.Tag> maxSize = map.getChild("max-size");
        Optional<Xml.Tag> evictionPolicy = map.getChild("eviction-policy");
        boolean obsolete = map.getChild("eviction-percentage").isPresent() || map.getChild("min-eviction-check-millis").isPresent();
        if (!maxSize.isPresent() && !evictionPolicy.isPresent() && !obsolete) {
            return map;
        }
        StringBuilder eviction = new StringBuilder("<eviction");
        evictionPolicy.flatMap(Xml.Tag::getValue).ifPresent(policy -> eviction.append(" eviction-policy=\"").append(policy.trim()).append('"'));
        maxSize.ifPresent(size -> {
            eviction.append(" max-size-policy=\"").append(attribute(size, "policy", "PER_NODE")).append('"');
            size.getValue().ifPresent(value -> eviction.append(" size=\"").append(value.trim()).append('"'));
        });
        eviction.append("/>");
        Xml.Tag first = maxSize.orElse(evictionPolicy.orElse(null));
        Xml.Tag replacement = first == null || !maxSize.isPresent() && !evictionPolicy.isPresent() ? null :
                Xml.Tag.build(eviction.toString()).withPrefix(first.getPrefix());
        boolean[] placed = {false};
        return map.withContent(ListUtils.map(content(map), content -> {
            if (content instanceof Xml.Tag) {
                String name = ((Xml.Tag) content).getName();
                if ("max-size".equals(name) || "eviction-policy".equals(name)) {
                    if (!placed[0] && replacement != null) {
                        placed[0] = true;
                        return replacement;
                    }
                    return null;
                }
                if ("eviction-percentage".equals(name) || "min-eviction-check-millis".equals(name)) {
                    return null;
                }
            }
            return content;
        }));
    }

    /**
     * Hazelcast 3 deprecated {@code <optimize-queries>true</optimize-queries>} for the
     * {@code <cache-deserialized-values>ALWAYS</cache-deserialized-values>} it set, and {@code false} left the
     * default, which Hazelcast 5 keeps.
     */
    private static Xml.Tag migrateOptimizeQueries(Xml.Tag map) {
        Optional<Xml.Tag> optimizeQueries = map.getChild("optimize-queries");
        if (!optimizeQueries.isPresent()) {
            return map;
        }
        boolean always = optimizeQueries.flatMap(Xml.Tag::getValue).map(v -> "true".equalsIgnoreCase(v.trim())).orElse(false) &&
                         !map.getChild("cache-deserialized-values").isPresent();
        return map.withContent(ListUtils.map(content(map), content -> {
            if (content instanceof Xml.Tag && "optimize-queries".equals(((Xml.Tag) content).getName())) {
                return always ? Xml.Tag.build("<cache-deserialized-values>ALWAYS</cache-deserialized-values>")
                        .withPrefix(content.getPrefix()) : null;
            }
            return content;
        }));
    }

    /**
     * Hazelcast 3 kept the statistics of every map entry. Hazelcast 4.2 only keeps them where
     * {@code <per-entry-stats-enabled>} is true, and a member refuses to start with a map whose merge policy
     * compares entries by them.
     */
    private static Xml.Tag enablePerEntryStats(Xml.Tag map) {
        Optional<Xml.Tag> mergePolicy = map.getChild("merge-policy");
        if (!mergePolicy.flatMap(Xml.Tag::getValue).map(MergePolicies::comparesEntryStatistics).orElse(false) ||
            map.getChild("per-entry-stats-enabled").isPresent()) {
            return map;
        }
        List<Content> content = new ArrayList<>(content(map));
        content.add(content.indexOf(mergePolicy.get()) + 1, Xml.Tag.build("<per-entry-stats-enabled>true</per-entry-stats-enabled>")
                .withPrefix(mergePolicy.get().getPrefix()));
        return map.withContent(content);
    }

    private static Xml.Tag splitBrainProtection(Xml.Tag tag) {
        Xml.Tag renamed = tag.withName(SPLIT_BRAIN_PROTECTION.getOrDefault(tag.getName(), tag.getName()));
        return renamed.withContent(ListUtils.map(content(renamed), content ->
                content instanceof Xml.Tag ? splitBrainProtection((Xml.Tag) content) : content));
    }

    @SuppressWarnings("unchecked")
    private static List<Content> content(Xml.Tag tag) {
        return tag.getContent() == null ? Collections.emptyList() : (List<Content>) tag.getContent();
    }

    private static String attribute(Xml.Tag tag, String name, String defaultValue) {
        for (Xml.Attribute attribute : tag.getAttributes()) {
            if (name.equals(attribute.getKeyAsString())) {
                return attribute.getValueAsString();
            }
        }
        return defaultValue;
    }
}
