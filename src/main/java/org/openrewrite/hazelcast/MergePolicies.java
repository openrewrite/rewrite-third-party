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

import org.jspecify.annotations.Nullable;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * The merge policies of Hazelcast 3 maps and replicated maps, and what Hazelcast 5 needs of them.
 */
final class MergePolicies {

    /**
     * Each Hazelcast 3 merge policy that Hazelcast 4.0 removed, and the policy that replaced it.
     */
    static final Map<String, String> REPLACEMENTS;

    static {
        Map<String, String> replacements = new HashMap<>();
        for (String structure : new String[]{"map", "replicatedmap"}) {
            String oldPackage = "com.hazelcast." + structure + ".merge.";
            replacements.put(oldPackage + "PutIfAbsentMapMergePolicy", "com.hazelcast.spi.merge.PutIfAbsentMergePolicy");
            replacements.put(oldPackage + "PassThroughMergePolicy", "com.hazelcast.spi.merge.PassThroughMergePolicy");
            replacements.put(oldPackage + "HigherHitsMapMergePolicy", "com.hazelcast.spi.merge.HigherHitsMergePolicy");
            replacements.put(oldPackage + "LatestUpdateMapMergePolicy", "com.hazelcast.spi.merge.LatestUpdateMergePolicy");
        }
        REPLACEMENTS = Collections.unmodifiableMap(replacements);
    }

    /**
     * The policies that compare map entries by their statistics, which Hazelcast 5 keeps only where a map's
     * per-entry statistics are enabled. Its {@code MergePolicyValidator} refuses a map with one of these otherwise.
     */
    private static final Set<String> COMPARING_ENTRY_STATISTICS = new HashSet<>(Arrays.asList(
            "HigherHitsMergePolicy", "LatestAccessMergePolicy", "LatestUpdateMergePolicy"));

    private MergePolicies() {
    }

    /**
     * @param policy a merge policy's class name, before or after the migration. Hazelcast 4 and 5 also take the
     *               simple name of one of their own.
     * @return whether that policy, on a map, needs the map's per-entry statistics in Hazelcast 5.
     */
    static boolean comparesEntryStatistics(@Nullable String policy) {
        if (policy == null) {
            return false;
        }
        String name = REPLACEMENTS.getOrDefault(policy.trim(), policy.trim());
        String simpleName = name.substring(name.lastIndexOf('.') + 1);
        return COMPARING_ENTRY_STATISTICS.contains(simpleName) &&
               (name.equals(simpleName) || name.equals("com.hazelcast.spi.merge." + simpleName));
    }
}
