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
import org.openrewrite.test.RecipeSpec;
import org.openrewrite.test.RewriteTest;

import static org.openrewrite.maven.Assertions.pomXml;

class FindLibrariesBuiltForHazelcast3Test implements RewriteTest {

    @Override
    public void defaults(RecipeSpec spec) {
        spec.recipe(new FindLibrariesBuiltForHazelcast3());
    }

    @DocumentExample
    @Test
    void vertxClusterManager() {
        rewriteRun(
          //language=xml
          pomXml(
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
        );
    }

    @Nested
    class NoChange {
        @Test
        void modulesOfTheRepositoryAreNoLibraries() {
            rewriteRun(
              //language=xml
              pomXml(
                """
                  <project>
                      <groupId>com.example</groupId>
                      <artifactId>parent</artifactId>
                      <version>1.0</version>
                      <packaging>pom</packaging>
                      <modules>
                          <module>core</module>
                          <module>app</module>
                      </modules>
                  </project>
                  """
              ),
              //language=xml
              pomXml(
                """
                  <project>
                      <parent>
                          <groupId>com.example</groupId>
                          <artifactId>parent</artifactId>
                          <version>1.0</version>
                      </parent>
                      <artifactId>core</artifactId>
                      <dependencies>
                          <dependency>
                              <groupId>com.hazelcast</groupId>
                              <artifactId>hazelcast</artifactId>
                              <version>3.12.13</version>
                          </dependency>
                      </dependencies>
                  </project>
                  """,
                spec -> spec.path("core/pom.xml")
              ),
              //language=xml
              pomXml(
                """
                  <project>
                      <parent>
                          <groupId>com.example</groupId>
                          <artifactId>parent</artifactId>
                          <version>1.0</version>
                      </parent>
                      <artifactId>app</artifactId>
                      <dependencies>
                          <dependency>
                              <groupId>com.example</groupId>
                              <artifactId>core</artifactId>
                              <version>1.0</version>
                          </dependency>
                      </dependencies>
                  </project>
                  """,
                spec -> spec.path("app/pom.xml")
              )
            );
        }

        @Test
        void springSessionFrom24RunsOnHazelcast4() {
            rewriteRun(
              //language=xml
              pomXml(
                """
                  <project>
                      <groupId>com.example</groupId>
                      <artifactId>app</artifactId>
                      <version>1.0</version>
                      <dependencies>
                          <dependency>
                              <groupId>org.springframework.session</groupId>
                              <artifactId>spring-session-hazelcast</artifactId>
                              <version>2.7.4</version>
                          </dependency>
                      </dependencies>
                  </project>
                  """
              )
            );
        }

        @Test
        void hazelcastModulesTheMigrationUpgrades() {
            rewriteRun(
              //language=xml
              pomXml(
                """
                  <project>
                      <groupId>com.example</groupId>
                      <artifactId>app</artifactId>
                      <version>1.0</version>
                      <dependencies>
                          <dependency>
                              <groupId>com.hazelcast</groupId>
                              <artifactId>hazelcast-spring</artifactId>
                              <version>3.12.13</version>
                          </dependency>
                          <dependency>
                              <groupId>com.hazelcast</groupId>
                              <artifactId>hazelcast-client</artifactId>
                              <version>3.12.13</version>
                          </dependency>
                      </dependencies>
                  </project>
                  """
              )
            );
        }
    }
}
