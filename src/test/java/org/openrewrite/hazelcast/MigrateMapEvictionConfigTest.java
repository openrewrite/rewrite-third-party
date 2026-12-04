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

class MigrateMapEvictionConfigTest implements RewriteTest {

    @Override
    public void defaults(RecipeSpec spec) {
        spec.recipe(new MigrateMapEvictionConfig())
          .parser(JavaParser.fromJavaVersion()
            .classpathFromResources(new InMemoryExecutionContext(), "hazelcast-3"))
          .afterTypeValidationOptions(TypeValidation.none());
    }

    @DocumentExample
    @Test
    void statements() {
        rewriteRun(
          //language=java
          java(
            """
              import com.hazelcast.config.EvictionPolicy;
              import com.hazelcast.config.MapConfig;
              import com.hazelcast.config.MaxSizeConfig;

              class Maps {
                  void configure(MapConfig mapConfig) {
                      mapConfig.setEvictionPolicy(EvictionPolicy.LRU);
                      mapConfig.setMaxSizeConfig(new MaxSizeConfig(1000, MaxSizeConfig.MaxSizePolicy.PER_NODE));
                      mapConfig.setEvictionPercentage(25);
                  }
              }
              """,
            """
              import com.hazelcast.config.EvictionPolicy;
              import com.hazelcast.config.MapConfig;
              import com.hazelcast.config.MaxSizeConfig;

              class Maps {
                  void configure(MapConfig mapConfig) {
                      mapConfig.getEvictionConfig().setEvictionPolicy(EvictionPolicy.LRU);
                      mapConfig.getEvictionConfig().setSize(1000).setMaxSizePolicy(MaxSizeConfig.MaxSizePolicy.PER_NODE);
                  }
              }
              """
          )
        );
    }

    @Test
    void chainThatBuildsANewMapConfig() {
        rewriteRun(
          //language=java
          java(
            """
              import com.hazelcast.config.EvictionPolicy;
              import com.hazelcast.config.InMemoryFormat;
              import com.hazelcast.config.MapConfig;

              class Maps {
                  MapConfig eventStore() {
                      return new MapConfig("event-store").setInMemoryFormat(InMemoryFormat.OBJECT)
                              .setBackupCount(1)
                              .setEvictionPolicy(EvictionPolicy.NONE)
                              .setTimeToLiveSeconds(60);
                  }
              }
              """,
            """
              import com.hazelcast.config.EvictionConfig;
              import com.hazelcast.config.EvictionPolicy;
              import com.hazelcast.config.InMemoryFormat;
              import com.hazelcast.config.MapConfig;

              class Maps {
                  MapConfig eventStore() {
                      return new MapConfig("event-store").setInMemoryFormat(InMemoryFormat.OBJECT)
                              .setBackupCount(1)
                              .setEvictionConfig(new EvictionConfig().setEvictionPolicy(EvictionPolicy.NONE).setMaxSizePolicy(MapConfig.DEFAULT_MAX_SIZE_POLICY).setSize(MapConfig.DEFAULT_MAX_SIZE))
                              .setTimeToLiveSeconds(60);
                  }
              }
              """
          )
        );
    }

    @Test
    void policyAndSizeInOneChain() {
        rewriteRun(
          //language=java
          java(
            """
              import com.hazelcast.config.EvictionPolicy;
              import com.hazelcast.config.MapConfig;
              import com.hazelcast.config.MaxSizeConfig;

              class Maps {
                  MapConfig sessions() {
                      return new MapConfig("sessions")
                              .setEvictionPolicy(EvictionPolicy.LRU)
                              .setMaxSizeConfig(new MaxSizeConfig(500, MaxSizeConfig.MaxSizePolicy.USED_HEAP_SIZE))
                              .setEvictionPercentage(25);
                  }
              }
              """,
            """
              import com.hazelcast.config.EvictionConfig;
              import com.hazelcast.config.EvictionPolicy;
              import com.hazelcast.config.MapConfig;
              import com.hazelcast.config.MaxSizeConfig;

              class Maps {
                  MapConfig sessions() {
                      return new MapConfig("sessions")
                              .setEvictionConfig(new EvictionConfig().setEvictionPolicy(EvictionPolicy.LRU).setMaxSizePolicy(MaxSizeConfig.MaxSizePolicy.USED_HEAP_SIZE).setSize(500));
                  }
              }
              """
          )
        );
    }

    @Test
    void chainOnAnExistingMapConfigThatSetsPolicyAndSize() {
        rewriteRun(
          //language=java
          java(
            """
              import com.hazelcast.config.Config;
              import com.hazelcast.config.EvictionPolicy;
              import com.hazelcast.config.MaxSizeConfig;

              class Maps {
                  void configure(Config config, int freeHeapPercentage) {
                      config.getMapConfig("history")
                              .setTimeToLiveSeconds(60)
                              .setMaxSizeConfig(new MaxSizeConfig(freeHeapPercentage, MaxSizeConfig.MaxSizePolicy.FREE_HEAP_PERCENTAGE))
                              .setEvictionPolicy(EvictionPolicy.LRU);
                  }
              }
              """,
            """
              import com.hazelcast.config.Config;
              import com.hazelcast.config.EvictionConfig;
              import com.hazelcast.config.EvictionPolicy;
              import com.hazelcast.config.MaxSizeConfig;

              class Maps {
                  void configure(Config config, int freeHeapPercentage) {
                      config.getMapConfig("history")
                              .setTimeToLiveSeconds(60)
                              .setEvictionConfig(new EvictionConfig().setEvictionPolicy(EvictionPolicy.LRU).setMaxSizePolicy(MaxSizeConfig.MaxSizePolicy.FREE_HEAP_PERCENTAGE).setSize(freeHeapPercentage));
                  }
              }
              """
          )
        );
    }

    @Nested
    class NoChange {
        @Test
        void chainOnAnExistingMapConfigIsLeftAlone() {
            rewriteRun(
              //language=java
              java(
                """
                  import com.hazelcast.config.Config;
                  import com.hazelcast.config.EvictionPolicy;

                  class Maps {
                      void configure(Config config) {
                          config.addMapConfig(config.getMapConfig("sessions").setEvictionPolicy(EvictionPolicy.LRU));
                      }
                  }
                  """
              )
            );
        }
    }
}
