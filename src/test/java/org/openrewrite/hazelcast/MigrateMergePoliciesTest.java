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

import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.openrewrite.DocumentExample;
import org.openrewrite.InMemoryExecutionContext;
import org.openrewrite.java.JavaParser;
import org.openrewrite.test.RecipeSpec;
import org.openrewrite.test.RewriteTest;
import org.openrewrite.test.TypeValidation;

import static org.openrewrite.java.Assertions.java;

class MigrateMergePoliciesTest implements RewriteTest {

    @Override
    public void defaults(RecipeSpec spec) {
        spec.recipe(new MigrateMergePolicies())
          .parser(JavaParser.fromJavaVersion()
            .classpathFromResources(new InMemoryExecutionContext(), "hazelcast-3"))
          .afterTypeValidationOptions(TypeValidation.none());
    }

    @DocumentExample
    @Test
    void mergePolicyName() {
        rewriteRun(
          //language=java
          java(
            """
              import com.hazelcast.config.MapConfig;

              class Merge {
                  void configure(MapConfig mapConfig) {
                      mapConfig.setMergePolicy("com.hazelcast.map.merge.PutIfAbsentMapMergePolicy");
                  }
              }
              """,
            """
              import com.hazelcast.config.MapConfig;

              class Merge {
                  void configure(MapConfig mapConfig) {
                      mapConfig.getMergePolicyConfig().setPolicy("com.hazelcast.spi.merge.PutIfAbsentMergePolicy");
                  }
              }
              """
          )
        );
    }

    @Test
    void policyComparingEntryStatisticsEnablesThem() {
        rewriteRun(
          //language=java
          java(
            """
              import com.hazelcast.config.MapConfig;
              import com.hazelcast.config.ReplicatedMapConfig;

              class Merge {
                  void configure(MapConfig mapConfig, ReplicatedMapConfig replicatedMapConfig) {
                      mapConfig.setMergePolicy("com.hazelcast.map.merge.LatestUpdateMapMergePolicy");
                      replicatedMapConfig.setMergePolicy("com.hazelcast.replicatedmap.merge.LatestUpdateMapMergePolicy");
                  }
              }
              """,
            """
              import com.hazelcast.config.MapConfig;
              import com.hazelcast.config.ReplicatedMapConfig;

              class Merge {
                  void configure(MapConfig mapConfig, ReplicatedMapConfig replicatedMapConfig) {
                      mapConfig.setPerEntryStatsEnabled(true).getMergePolicyConfig().setPolicy("com.hazelcast.spi.merge.LatestUpdateMergePolicy");
                      replicatedMapConfig.getMergePolicyConfig().setPolicy("com.hazelcast.spi.merge.LatestUpdateMergePolicy");
                  }
              }
              """
          )
        );
    }

    @Test
    void mergePolicyConfigComparingEntryStatisticsEnablesThem() {
        rewriteRun(
          //language=java
          java(
            """
              import com.hazelcast.config.MapConfig;
              import com.hazelcast.config.MergePolicyConfig;
              import com.hazelcast.spi.merge.HigherHitsMergePolicy;
              import com.hazelcast.spi.merge.LatestAccessMergePolicy;

              class Merge {
                  void configure(MapConfig hits, MapConfig access) {
                      hits.getMergePolicyConfig().setPolicy(HigherHitsMergePolicy.class.getName());
                      access.setMergePolicyConfig(new MergePolicyConfig(LatestAccessMergePolicy.class.getName(), 100));
                  }
              }
              """,
            """
              import com.hazelcast.config.MapConfig;
              import com.hazelcast.config.MergePolicyConfig;
              import com.hazelcast.spi.merge.HigherHitsMergePolicy;
              import com.hazelcast.spi.merge.LatestAccessMergePolicy;

              class Merge {
                  void configure(MapConfig hits, MapConfig access) {
                      hits.setPerEntryStatsEnabled(true).getMergePolicyConfig().setPolicy(HigherHitsMergePolicy.class.getName());
                      access.setPerEntryStatsEnabled(true).setMergePolicyConfig(new MergePolicyConfig(LatestAccessMergePolicy.class.getName(), 100));
                  }
              }
              """
          )
        );
    }

    @Nested
    class NoChange {
        @Test
        void policyNotComparingEntryStatistics() {
            rewriteRun(
              //language=java
              java(
                """
                  import com.hazelcast.config.MapConfig;
                  import com.hazelcast.spi.merge.PutIfAbsentMergePolicy;

                  class Merge {
                      void configure(MapConfig mapConfig) {
                          mapConfig.getMergePolicyConfig().setPolicy(PutIfAbsentMergePolicy.class.getName());
                      }
                  }
                  """
              )
            );
        }
    }
}
