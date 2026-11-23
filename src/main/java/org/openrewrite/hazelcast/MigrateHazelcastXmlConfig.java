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

import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class MigrateHazelcastXmlConfig extends Recipe {

    private static final Pattern SCHEMA = Pattern.compile("hazelcast-(client-)?config-3\\.\\d+\\.xsd");

    private static final Map<String, String> MERGE_POLICIES = new HashMap<>();

    static {
        for (String structure : new String[]{"map", "replicatedmap"}) {
            String oldPackage = "com.hazelcast." + structure + ".merge.";
            MERGE_POLICIES.put(oldPackage + "PutIfAbsentMapMergePolicy", "com.hazelcast.spi.merge.PutIfAbsentMergePolicy");
            MERGE_POLICIES.put(oldPackage + "PassThroughMergePolicy", "com.hazelcast.spi.merge.PassThroughMergePolicy");
            MERGE_POLICIES.put(oldPackage + "HigherHitsMapMergePolicy", "com.hazelcast.spi.merge.HigherHitsMergePolicy");
            MERGE_POLICIES.put(oldPackage + "LatestUpdateMapMergePolicy", "com.hazelcast.spi.merge.LatestUpdateMergePolicy");
        }
    }

    @Getter
    final String displayName = "Migrate Hazelcast XML configuration to Hazelcast 5";

    @Getter
    final String description = "Hazelcast 4.0 validates its XML configuration against a schema that no longer has some Hazelcast 3 " +
            "elements. In a `hazelcast` or `hazelcast-client` configuration file, this replaces `<group>` by " +
            "`<cluster-name>`, a map's `<max-size>` and `<eviction-policy>` by `<eviction>`, removes its " +
            "`<eviction-percentage>` and `<min-eviction-check-millis>`, removes `<management-center>`, whose URL " +
            "Hazelcast 4.0 no longer takes, renames the map merge policies that moved to `com.hazelcast.spi.merge`, " +
            "and points the schema location at the Hazelcast 5 schema.";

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
                        if ("management-center".equals(child.getName())) {
                            return null;
                        }
                        return child;
                    }));
                }
                if ("map".equals(t.getName()) && parent != null && "hazelcast".equals(parent.getName()) && topLevel) {
                    return migrateEviction(t);
                }
                if ("merge-policy".equals(t.getName()) && t.getValue().isPresent()) {
                    String replacement = MERGE_POLICIES.get(t.getValue().get().trim());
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
