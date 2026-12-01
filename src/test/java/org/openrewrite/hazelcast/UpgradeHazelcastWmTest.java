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

class UpgradeHazelcastWmTest implements RewriteTest {

    @Override
    public void defaults(RecipeSpec spec) {
        spec.recipe(new UpgradeHazelcastWm());
    }

    @DocumentExample
    @Test
    void versionPropertySharedWithHazelcast() {
        rewriteRun(
          //language=xml
          pomXml(
            """
              <project>
                  <groupId>com.example</groupId>
                  <artifactId>app</artifactId>
                  <version>1.0</version>
                  <properties>
                      <hazelcast.version>3.7</hazelcast.version>
                  </properties>
                  <dependencies>
                      <dependency>
                          <groupId>com.hazelcast</groupId>
                          <artifactId>hazelcast</artifactId>
                          <version>${hazelcast.version}</version>
                      </dependency>
                      <dependency>
                          <groupId>com.hazelcast</groupId>
                          <artifactId>hazelcast-wm</artifactId>
                          <version>${hazelcast.version}</version>
                      </dependency>
                  </dependencies>
              </project>
              """,
            """
              <project>
                  <groupId>com.example</groupId>
                  <artifactId>app</artifactId>
                  <version>1.0</version>
                  <properties>
                      <hazelcast.version>3.7</hazelcast.version>
                  </properties>
                  <dependencies>
                      <dependency>
                          <groupId>com.hazelcast</groupId>
                          <artifactId>hazelcast</artifactId>
                          <version>${hazelcast.version}</version>
                      </dependency>
                      <dependency>
                          <groupId>com.hazelcast</groupId>
                          <artifactId>hazelcast-wm</artifactId>
                          <version>4.0</version>
                      </dependency>
                  </dependencies>
              </project>
              """
          )
        );
    }

    @Test
    void versionPropertyOfItsOwn() {
        rewriteRun(
          //language=xml
          pomXml(
            """
              <project>
                  <groupId>com.example</groupId>
                  <artifactId>app</artifactId>
                  <version>1.0</version>
                  <properties>
                      <hazelcast-wm.version>3.7</hazelcast-wm.version>
                  </properties>
                  <dependencies>
                      <dependency>
                          <groupId>com.hazelcast</groupId>
                          <artifactId>hazelcast-wm</artifactId>
                          <version>${hazelcast-wm.version}</version>
                      </dependency>
                  </dependencies>
              </project>
              """,
            """
              <project>
                  <groupId>com.example</groupId>
                  <artifactId>app</artifactId>
                  <version>1.0</version>
                  <properties>
                      <hazelcast-wm.version>4.0</hazelcast-wm.version>
                  </properties>
                  <dependencies>
                      <dependency>
                          <groupId>com.hazelcast</groupId>
                          <artifactId>hazelcast-wm</artifactId>
                          <version>${hazelcast-wm.version}</version>
                      </dependency>
                  </dependencies>
              </project>
              """
          )
        );
    }

    @Test
    void literalVersion() {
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
                          <artifactId>hazelcast-wm</artifactId>
                          <version>3.8.3</version>
                      </dependency>
                  </dependencies>
              </project>
              """,
            """
              <project>
                  <groupId>com.example</groupId>
                  <artifactId>app</artifactId>
                  <version>1.0</version>
                  <dependencies>
                      <dependency>
                          <groupId>com.hazelcast</groupId>
                          <artifactId>hazelcast-wm</artifactId>
                          <version>4.0</version>
                      </dependency>
                  </dependencies>
              </project>
              """
          )
        );
    }

    @Test
    void versionManagedByParent() {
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
                      <module>app</module>
                  </modules>
                  <dependencyManagement>
                      <dependencies>
                          <dependency>
                              <groupId>com.hazelcast</groupId>
                              <artifactId>hazelcast</artifactId>
                              <version>${hazelcast.version}</version>
                          </dependency>
                          <dependency>
                              <groupId>com.hazelcast</groupId>
                              <artifactId>hazelcast-wm</artifactId>
                              <version>${hazelcast.version}</version>
                          </dependency>
                      </dependencies>
                  </dependencyManagement>
                  <properties>
                      <hazelcast.version>3.7</hazelcast.version>
                  </properties>
              </project>
              """,
            """
              <project>
                  <groupId>com.example</groupId>
                  <artifactId>parent</artifactId>
                  <version>1.0</version>
                  <packaging>pom</packaging>
                  <modules>
                      <module>app</module>
                  </modules>
                  <dependencyManagement>
                      <dependencies>
                          <dependency>
                              <groupId>com.hazelcast</groupId>
                              <artifactId>hazelcast</artifactId>
                              <version>${hazelcast.version}</version>
                          </dependency>
                          <dependency>
                              <groupId>com.hazelcast</groupId>
                              <artifactId>hazelcast-wm</artifactId>
                              <version>4.0</version>
                          </dependency>
                      </dependencies>
                  </dependencyManagement>
                  <properties>
                      <hazelcast.version>3.7</hazelcast.version>
                  </properties>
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
                  <artifactId>app</artifactId>
                  <dependencies>
                      <dependency>
                          <groupId>com.hazelcast</groupId>
                          <artifactId>hazelcast-wm</artifactId>
                      </dependency>
                  </dependencies>
              </project>
              """,
            spec -> spec.path("app/pom.xml")
          )
        );
    }

    @Nested
    class NoChange {
        @Test
        void alreadyOnHazelcast4() {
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
                              <artifactId>hazelcast-wm</artifactId>
                              <version>4.0</version>
                          </dependency>
                      </dependencies>
                  </project>
                  """
              )
            );
        }
    }
}
