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

class MergeHazelcastDependenciesTest implements RewriteTest {

    @Override
    public void defaults(RecipeSpec spec) {
        spec.recipe(new MergeHazelcastDependencies());
    }

    @DocumentExample
    @Test
    void clientBesideTheMember() {
        rewriteRun(
          //language=xml
          pomXml(
            """
              <project>
                  <groupId>com.example</groupId>
                  <artifactId>app</artifactId>
                  <version>1.0</version>
                  <properties>
                      <hazelcast.version>3.12.13</hazelcast.version>
                  </properties>
                  <dependencies>
                      <dependency>
                          <groupId>com.hazelcast</groupId>
                          <artifactId>hazelcast-client</artifactId>
                          <version>${hazelcast.version}</version>
                      </dependency>
                      <dependency>
                          <groupId>com.hazelcast</groupId>
                          <artifactId>hazelcast</artifactId>
                          <version>${hazelcast.version}</version>
                          <scope>test</scope>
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
                      <hazelcast.version>3.12.13</hazelcast.version>
                  </properties>
                  <dependencies>
                      <dependency>
                          <groupId>com.hazelcast</groupId>
                          <artifactId>hazelcast</artifactId>
                          <version>${hazelcast.version}</version>
                      </dependency>
                  </dependencies>
              </project>
              """
          )
        );
    }

    @Test
    void keepsTheMemberWhoseVersionIsAProperty() {
        rewriteRun(
          //language=xml
          pomXml(
            """
              <project>
                  <groupId>com.example</groupId>
                  <artifactId>app</artifactId>
                  <version>1.0</version>
                  <properties>
                      <hazelcast.version>3.12.13</hazelcast.version>
                  </properties>
                  <dependencies>
                      <dependency>
                          <groupId>com.hazelcast</groupId>
                          <artifactId>hazelcast</artifactId>
                          <version>3.12.13</version>
                          <scope>provided</scope>
                      </dependency>
                      <dependency>
                          <groupId>com.hazelcast</groupId>
                          <artifactId>hazelcast</artifactId>
                          <version>${hazelcast.version}</version>
                          <scope>test</scope>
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
                      <hazelcast.version>3.12.13</hazelcast.version>
                  </properties>
                  <dependencies>
                      <dependency>
                          <groupId>com.hazelcast</groupId>
                          <artifactId>hazelcast</artifactId>
                          <version>${hazelcast.version}</version>
                          <scope>provided</scope>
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
        void clientWithoutTheMember() {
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
                              <artifactId>hazelcast-client</artifactId>
                              <version>3.12.13</version>
                          </dependency>
                      </dependencies>
                  </project>
                  """
              )
            );
        }

        @Test
        void pluginDependencies() {
            rewriteRun(
              //language=xml
              pomXml(
                """
                  <project>
                      <groupId>com.example</groupId>
                      <artifactId>app</artifactId>
                      <version>1.0</version>
                      <build>
                          <plugins>
                              <plugin>
                                  <groupId>org.codehaus.mojo</groupId>
                                  <artifactId>exec-maven-plugin</artifactId>
                                  <version>3.1.0</version>
                                  <dependencies>
                                      <dependency>
                                          <groupId>com.hazelcast</groupId>
                                          <artifactId>hazelcast</artifactId>
                                          <version>3.12.13</version>
                                      </dependency>
                                      <dependency>
                                          <groupId>com.hazelcast</groupId>
                                          <artifactId>hazelcast-client</artifactId>
                                          <version>3.12.13</version>
                                      </dependency>
                                  </dependencies>
                              </plugin>
                          </plugins>
                      </build>
                  </project>
                  """
              )
            );
        }
    }
}
