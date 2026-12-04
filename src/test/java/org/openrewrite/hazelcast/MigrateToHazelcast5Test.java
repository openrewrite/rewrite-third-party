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

import org.junit.jupiter.api.Test;
import org.openrewrite.DocumentExample;
import org.openrewrite.InMemoryExecutionContext;
import org.openrewrite.java.JavaParser;
import org.openrewrite.test.RecipeSpec;
import org.openrewrite.test.RewriteTest;
import org.openrewrite.test.TypeValidation;

import static org.openrewrite.java.Assertions.*;
import static org.openrewrite.maven.Assertions.pomXml;

class MigrateToHazelcast5Test implements RewriteTest {

    @Override
    public void defaults(RecipeSpec spec) {
        spec.recipeFromResources("org.openrewrite.hazelcast.MigrateToHazelcast5")
          .parser(JavaParser.fromJavaVersion()
            .classpathFromResources(new InMemoryExecutionContext(), "hazelcast-3", "hazelcast-client-3", "hazelcast-spring-3"))
          .afterTypeValidationOptions(TypeValidation.none());
    }

    @DocumentExample
    @Test
    void jhipsterCacheConfiguration() {
        rewriteRun(
          //language=java
          java(
            """
              import com.hazelcast.config.Config;
              import com.hazelcast.config.EvictionPolicy;
              import com.hazelcast.config.MapConfig;
              import com.hazelcast.config.MaxSizeConfig;
              import com.hazelcast.core.Hazelcast;
              import com.hazelcast.core.HazelcastInstance;

              class CacheConfiguration {
                  HazelcastInstance hazelcastInstance() {
                      Config config = new Config();
                      config.setInstanceName("app");
                      config.getGroupConfig().setName("app").setPassword("secret");
                      config.getNetworkConfig().getJoin().getMulticastConfig().setEnabled(false);
                      config.getMapConfigs().put("default", initializeDefaultMapConfig());
                      return Hazelcast.newHazelcastInstance(config);
                  }

                  private MapConfig initializeDefaultMapConfig() {
                      MapConfig mapConfig = new MapConfig();
                      mapConfig.setBackupCount(0);
                      mapConfig.setEvictionPolicy(EvictionPolicy.LRU);
                      mapConfig.setMaxSizeConfig(new MaxSizeConfig(0, MaxSizeConfig.MaxSizePolicy.USED_HEAP_SIZE));
                      return mapConfig;
                  }
              }
              """,
            """
              import com.hazelcast.config.Config;
              import com.hazelcast.config.EvictionPolicy;
              import com.hazelcast.config.MapConfig;
              import com.hazelcast.config.MaxSizePolicy;
              import com.hazelcast.core.Hazelcast;
              import com.hazelcast.core.HazelcastInstance;

              class CacheConfiguration {
                  HazelcastInstance hazelcastInstance() {
                      Config config = new Config();
                      config.setInstanceName("app");
                      config.setClusterName("app");
                      config.getNetworkConfig().getJoin().getMulticastConfig().setEnabled(false);
                      config.getMapConfigs().put("default", initializeDefaultMapConfig());
                      return Hazelcast.newHazelcastInstance(config);
                  }

                  private MapConfig initializeDefaultMapConfig() {
                      MapConfig mapConfig = new MapConfig();
                      mapConfig.setBackupCount(0);
                      mapConfig.getEvictionConfig().setEvictionPolicy(EvictionPolicy.LRU);
                      mapConfig.getEvictionConfig().setSize(0).setMaxSizePolicy(MaxSizePolicy.USED_HEAP_SIZE);
                      return mapConfig;
                  }
              }
              """
          )
        );
    }

    @Test
    void relocatedTypesAndCpSubsystem() {
        rewriteRun(
          //language=java
          java(
            """
              import com.hazelcast.core.HazelcastInstance;
              import com.hazelcast.core.ILock;
              import com.hazelcast.core.IMap;
              import com.hazelcast.core.ITopic;
              import com.hazelcast.core.Member;

              class Service {
                  void run(HazelcastInstance hz) {
                      IMap<String, String> map = hz.getMap("map");
                      ITopic<String> topic = hz.getTopic("topic");
                      ILock lock = hz.getLock("lock");
                      lock.lock();
                      try {
                          Member member = hz.getCluster().getLocalMember();
                          map.put(member.getUuid(), "x");
                          topic.publish("member " + member.getUuid());
                      } finally {
                          lock.unlock();
                      }
                  }
              }
              """,
            """
              import com.hazelcast.cluster.Member;
              import com.hazelcast.core.HazelcastInstance;
              import com.hazelcast.cp.lock.FencedLock;
              import com.hazelcast.map.IMap;
              import com.hazelcast.topic.ITopic;

              class Service {
                  void run(HazelcastInstance hz) {
                      IMap<String, String> map = hz.getMap("map");
                      ITopic<String> topic = hz.getTopic("topic");
                      FencedLock lock = hz.getCPSubsystem().getLock("lock");
                      lock.lock();
                      try {
                          Member member = hz.getCluster().getLocalMember();
                          map.put(member.getUuid().toString(), "x");
                          topic.publish("member " + member.getUuid());
                      } finally {
                          lock.unlock();
                      }
                  }
              }
              """
          )
        );
    }

    @Test
    void evictionPolicyNestedInMapConfig() {
        rewriteRun(
          spec -> spec.parser(JavaParser.fromJavaVersion().dependsOn(
            //language=java
            """
              package com.hazelcast.config;

              public class MapConfig {
                  public enum EvictionPolicy { LRU, LFU, NONE }

                  public MapConfig(String name) {
                  }

                  public MapConfig setEvictionPolicy(EvictionPolicy evictionPolicy) {
                      return this;
                  }
              }
              """
          )),
          //language=java
          java(
            """
              import com.hazelcast.config.MapConfig;
              import com.hazelcast.config.MapConfig.EvictionPolicy;

              class Maps {
                  MapConfig create(String name) {
                      MapConfig mapConfig = new MapConfig(name);
                      mapConfig.setEvictionPolicy(EvictionPolicy.NONE);
                      return mapConfig;
                  }
              }
              """,
            """
              import com.hazelcast.config.EvictionPolicy;
              import com.hazelcast.config.MapConfig;

              class Maps {
                  MapConfig create(String name) {
                      MapConfig mapConfig = new MapConfig(name);
                      mapConfig.getEvictionConfig().setEvictionPolicy(EvictionPolicy.NONE);
                      return mapConfig;
                  }
              }
              """
          )
        );
    }

    @Test
    void migratedWhereTheBuildDeclaresHazelcast() {
        rewriteRun(
          mavenProject("app",
            srcMainJava(
              version(
                //language=java
                java(
                  """
                    import com.hazelcast.core.IMap;

                    class Cache {
                        IMap<String, String> map;
                    }
                    """,
                  """
                    import com.hazelcast.map.IMap;

                    class Cache {
                        IMap<String, String> map;
                    }
                    """
                ),
                8)
            ),
            pomXml(
              //language=xml
              """
                <project>
                    <groupId>com.example</groupId>
                    <artifactId>app</artifactId>
                    <version>1.0</version>
                    <dependencies>
                        <dependency>
                            <groupId>com.hazelcast</groupId>
                            <artifactId>hazelcast</artifactId>
                            <version>3.12.13</version>
                        </dependency>
                    </dependencies>
                </project>
                """,
              //language=xml
              """
                <project>
                    <groupId>com.example</groupId>
                    <artifactId>app</artifactId>
                    <version>1.0</version>
                    <dependencies>
                        <dependency>
                            <groupId>com.hazelcast</groupId>
                            <artifactId>hazelcast</artifactId>
                            <version>5.3.8</version>
                        </dependency>
                    </dependencies>
                </project>
                """
            )
          )
        );
    }

    @Test
    void leftAloneWhereHazelcastComesFromAnotherLibrary() {
        rewriteRun(
          mavenProject("app",
            srcMainJava(
              version(
                //language=java
                java(
                  """
                    import com.hazelcast.core.IMap;

                    class Sessions {
                        IMap<String, Object> sessions;
                    }
                    """
                ),
                8)
            ),
            pomXml(
              //language=xml
              """
                <project>
                    <parent>
                        <groupId>org.springframework.boot</groupId>
                        <artifactId>spring-boot-starter-parent</artifactId>
                        <version>2.3.1.RELEASE</version>
                    </parent>
                    <groupId>com.example</groupId>
                    <artifactId>app</artifactId>
                    <version>1.0</version>
                    <dependencies>
                        <dependency>
                            <groupId>org.springframework.session</groupId>
                            <artifactId>spring-session-hazelcast</artifactId>
                        </dependency>
                    </dependencies>
                </project>
                """,
              """
                <!--~~(Built for Hazelcast 3, so this repository stays on it: org.springframework.session:spring-session-hazelcast:2.3.0.RELEASE (Hazelcast 3.12.7))~~>--><project>
                    <parent>
                        <groupId>org.springframework.boot</groupId>
                        <artifactId>spring-boot-starter-parent</artifactId>
                        <version>2.3.1.RELEASE</version>
                    </parent>
                    <groupId>com.example</groupId>
                    <artifactId>app</artifactId>
                    <version>1.0</version>
                    <dependencies>
                        <dependency>
                            <groupId>org.springframework.session</groupId>
                            <artifactId>spring-session-hazelcast</artifactId>
                        </dependency>
                    </dependencies>
                </project>
                """
            )
          )
        );
    }

    @Test
    void leftAloneWhereALibraryIsBuiltForHazelcast3() {
        rewriteRun(
          mavenProject("app",
            srcMainJava(
              version(
                //language=java
                java(
                  """
                    import com.hazelcast.core.IMap;

                    class Sessions {
                        IMap<String, Object> sessions;
                    }
                    """
                ),
                8)
            ),
            pomXml(
              //language=xml
              """
                <project>
                    <groupId>com.example</groupId>
                    <artifactId>app</artifactId>
                    <version>1.0</version>
                    <dependencies>
                        <dependency>
                            <groupId>com.hazelcast</groupId>
                            <artifactId>hazelcast</artifactId>
                            <version>3.12.13</version>
                        </dependency>
                        <dependency>
                            <groupId>io.vertx</groupId>
                            <artifactId>vertx-hazelcast</artifactId>
                            <version>3.9.16</version>
                        </dependency>
                    </dependencies>
                </project>
                """,
              """
                <!--~~(Built for Hazelcast 3, so this repository stays on it: io.vertx:vertx-hazelcast:3.9.16 (Hazelcast 3.12.13))~~>--><project>
                    <groupId>com.example</groupId>
                    <artifactId>app</artifactId>
                    <version>1.0</version>
                    <dependencies>
                        <dependency>
                            <groupId>com.hazelcast</groupId>
                            <artifactId>hazelcast</artifactId>
                            <version>3.12.13</version>
                        </dependency>
                        <dependency>
                            <groupId>io.vertx</groupId>
                            <artifactId>vertx-hazelcast</artifactId>
                            <version>3.9.16</version>
                        </dependency>
                    </dependencies>
                </project>
                """
            )
          )
        );
    }

    @Test
    void utilities() {
        rewriteRun(
          //language=java
          java(
            """
              import com.hazelcast.util.HashUtil;
              import com.hazelcast.util.function.Supplier;

              class Hashes {
                  long hash(byte[] bytes) {
                      return HashUtil.MurmurHash3_x64_64(bytes, 0, bytes.length);
                  }

                  Supplier<String> name() {
                      return () -> "hashes";
                  }
              }
              """,
            """
              import com.hazelcast.internal.util.HashUtil;

              import java.util.function.Supplier;

              class Hashes {
                  long hash(byte[] bytes) {
                      return HashUtil.MurmurHash3_x64_64(bytes, 0, bytes.length);
                  }

                  Supplier<String> name() {
                      return () -> "hashes";
                  }
              }
              """
          )
        );
    }
}
