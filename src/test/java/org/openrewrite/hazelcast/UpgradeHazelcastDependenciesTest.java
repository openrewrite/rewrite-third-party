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
import org.openrewrite.test.SourceSpecs;
import org.openrewrite.test.RewriteTest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.openrewrite.java.Assertions.*;
import static org.openrewrite.maven.Assertions.pomXml;

class UpgradeHazelcastDependenciesTest implements RewriteTest {

    @Override
    public void defaults(RecipeSpec spec) {
        spec.recipeFromResources("org.openrewrite.hazelcast.UpgradeHazelcastDependencies");
    }

    //language=xml
    private static final String POM = """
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
              <dependency>
                  <groupId>com.hazelcast</groupId>
                  <artifactId>hazelcast-client</artifactId>
                  <version>${hazelcast.version}</version>
              </dependency>
              <dependency>
                  <groupId>com.hazelcast</groupId>
                  <artifactId>hazelcast-hibernate52</artifactId>
                  <version>1.3.2</version>
              </dependency>
          </dependencies>
      </project>
      """;

    @DocumentExample
    @Test
    void lastJava8LineWhereJavaIsOlderThan17() {
        rewriteRun(
          mavenProject("app",
            srcMainJava(
              version(
                //language=java
                java("class App {}"),
                8)
            ),
            pomXml(POM,
              //language=xml
              """
              <project>
                  <groupId>com.example</groupId>
                  <artifactId>app</artifactId>
                  <version>1.0</version>
                  <properties>
                      <hazelcast.version>5.3.8</hazelcast.version>
                  </properties>
                  <dependencies>
                      <dependency>
                          <groupId>com.hazelcast</groupId>
                          <artifactId>hazelcast</artifactId>
                          <version>${hazelcast.version}</version>
                      </dependency>
                      <dependency>
                          <groupId>com.hazelcast</groupId>
                          <artifactId>hazelcast-hibernate52</artifactId>
                          <version>2.2.1</version>
                      </dependency>
                  </dependencies>
              </project>
              """
            )
          )
        );
    }

    @Test
    void newestWhereJavaIs17OrNewer() {
        rewriteRun(
          mavenProject("app",
            srcMainJava(
              version(
                //language=java
                java("class App {}"),
                17)
            ),
            // Newer than the 5.3 line, which is the last for Java 8
            pomXml(POM, spec -> spec.after(pom -> assertThat(pom)
              .containsPattern("<hazelcast.version>5\\.([4-9]|[1-9]\\d+)\\.\\d+</hazelcast.version>")
              .doesNotContain("hazelcast-client")
              .contains("<version>2.2.1</version>")
              .actual()))
          )
        );
    }

    @Test
    void allInOneJarManagedByParent() {
        rewriteRun(
          spec -> spec.parser(JavaParser.fromJavaVersion().classpathFromResources(new InMemoryExecutionContext(), "hazelcast-3")),
          pomXml(
            //language=xml
            """
              <project>
                  <parent>
                      <groupId>org.springframework.boot</groupId>
                      <artifactId>spring-boot-starter-parent</artifactId>
                      <version>2.1.3.RELEASE</version>
                  </parent>
                  <groupId>com.example</groupId>
                  <artifactId>parent</artifactId>
                  <version>1.0</version>
                  <packaging>pom</packaging>
                  <modules>
                      <module>app</module>
                  </modules>
                  <properties>
                      <hazelcast.version>3.11</hazelcast.version>
                  </properties>
                  <dependencyManagement>
                      <dependencies>
                          <dependency>
                              <groupId>com.hazelcast</groupId>
                              <artifactId>hazelcast-all</artifactId>
                              <version>${hazelcast.version}</version>
                          </dependency>
                      </dependencies>
                  </dependencyManagement>
              </project>
              """,
            //language=xml
            """
              <project>
                  <parent>
                      <groupId>org.springframework.boot</groupId>
                      <artifactId>spring-boot-starter-parent</artifactId>
                      <version>2.1.3.RELEASE</version>
                  </parent>
                  <groupId>com.example</groupId>
                  <artifactId>parent</artifactId>
                  <version>1.0</version>
                  <packaging>pom</packaging>
                  <modules>
                      <module>app</module>
                  </modules>
                  <properties>
                      <hazelcast.version>3.11</hazelcast.version>
                  </properties>
                  <dependencyManagement>
                      <dependencies>
                          <dependency>
                              <groupId>com.hazelcast</groupId>
                              <artifactId>hazelcast</artifactId>
                              <version>5.3.8</version>
                          </dependency>
                      </dependencies>
                  </dependencyManagement>
              </project>
              """
          ),
          mavenProject("app",
            usesHazelcast(),
            pomXml(
              //language=xml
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
                            <artifactId>hazelcast-all</artifactId>
                        </dependency>
                    </dependencies>
                </project>
                """,
              //language=xml
              """
                <project>
                    <parent>
                        <groupId>com.example</groupId>
                        <artifactId>parent</artifactId>
                        <version>1.0</version>
                    </parent>
                    <artifactId>app</artifactId>
                    <properties>
                        <hazelcast.version>5.3.8</hazelcast.version>
                    </properties>
                    <dependencies>
                        <dependency>
                            <groupId>com.hazelcast</groupId>
                            <artifactId>hazelcast</artifactId>
                        </dependency>
                    </dependencies>
                </project>
                """
            )
          )
        );
    }

    @Test
    void allInOneJarOfAModuleManagedByItsParent() {
        rewriteRun(
          spec -> spec.parser(JavaParser.fromJavaVersion().classpathFromResources(new InMemoryExecutionContext(), "hazelcast-3")),
          pomXml(
            //language=xml
            """
              <project>
                  <groupId>com.example</groupId>
                  <artifactId>parent</artifactId>
                  <version>1.0</version>
                  <packaging>pom</packaging>
                  <modules>
                      <module>app</module>
                  </modules>
                  <properties>
                      <hazelcast.version>3.6.2</hazelcast.version>
                  </properties>
                  <dependencyManagement>
                      <dependencies>
                          <dependency>
                              <groupId>com.hazelcast</groupId>
                              <artifactId>hazelcast-all</artifactId>
                              <version>${hazelcast.version}</version>
                          </dependency>
                      </dependencies>
                  </dependencyManagement>
              </project>
              """,
            spec -> spec.after(pom -> assertThat(pom)
              .contains("<artifactId>hazelcast</artifactId>")
              .doesNotContain("hazelcast-all")
              .actual())
          ),
          mavenProject("app",
            usesHazelcast(),
            pomXml(
              //language=xml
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
                            <artifactId>hazelcast-all</artifactId>
                        </dependency>
                    </dependencies>
                </project>
                """,
              //language=xml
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
                            <artifactId>hazelcast</artifactId>
                        </dependency>
                    </dependencies>
                </project>
                """
            )
          )
        );
    }

    @Test
    void versionManagedBySpringBoot() {
        rewriteRun(
          spec -> spec.parser(JavaParser.fromJavaVersion().classpathFromResources(new InMemoryExecutionContext(), "hazelcast-3")),
          mavenProject("app",
            usesHazelcast(),
            pomXml(
              //language=xml
              """
                <project>
                    <parent>
                        <groupId>org.springframework.boot</groupId>
                        <artifactId>spring-boot-starter-parent</artifactId>
                        <version>2.0.5.RELEASE</version>
                    </parent>
                    <groupId>com.example</groupId>
                    <artifactId>app</artifactId>
                    <version>1.0</version>
                    <dependencies>
                        <dependency>
                            <groupId>com.hazelcast</groupId>
                            <artifactId>hazelcast</artifactId>
                        </dependency>
                        <dependency>
                            <groupId>com.hazelcast</groupId>
                            <artifactId>hazelcast-spring</artifactId>
                        </dependency>
                    </dependencies>
                </project>
                """,
              //language=xml
              """
                <project>
                    <parent>
                        <groupId>org.springframework.boot</groupId>
                        <artifactId>spring-boot-starter-parent</artifactId>
                        <version>2.0.5.RELEASE</version>
                    </parent>
                    <groupId>com.example</groupId>
                    <artifactId>app</artifactId>
                    <version>1.0</version>
                    <properties>
                        <hazelcast.version>5.3.8</hazelcast.version>
                    </properties>
                    <dependencies>
                        <dependency>
                            <groupId>com.hazelcast</groupId>
                            <artifactId>hazelcast</artifactId>
                        </dependency>
                        <dependency>
                            <groupId>com.hazelcast</groupId>
                            <artifactId>hazelcast-spring</artifactId>
                        </dependency>
                    </dependencies>
                </project>
                """
            )
          )
        );
    }

    @Test
    void clientWithLiteralVersion() {
        rewriteRun(
          spec -> spec.parser(JavaParser.fromJavaVersion().classpathFromResources(new InMemoryExecutionContext(), "hazelcast-3")),
          mavenProject("app",
            usesHazelcast(),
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
                            <artifactId>hazelcast-client</artifactId>
                            <version>3.9.4</version>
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
    void addedWhereOnlyTransitive() {
        rewriteRun(
          spec -> spec.parser(JavaParser.fromJavaVersion().classpathFromResources(new InMemoryExecutionContext(), "hazelcast-3")),
          mavenProject("app",
            usesHazelcast(),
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
                    <properties>
                        <hazelcast.version>5.3.8</hazelcast.version>
                    </properties>
                    <dependencies>
                        <dependency>
                            <groupId>com.hazelcast</groupId>
                            <artifactId>hazelcast</artifactId>
                        </dependency>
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
    void clientVersionPropertyInParent() {
        rewriteRun(
          spec -> spec.parser(JavaParser.fromJavaVersion().classpathFromResources(new InMemoryExecutionContext(), "hazelcast-3")),
          pomXml(
            //language=xml
            """
              <project>
                  <groupId>com.example</groupId>
                  <artifactId>parent</artifactId>
                  <version>1.0</version>
                  <packaging>pom</packaging>
                  <modules>
                      <module>app</module>
                  </modules>
                  <properties>
                      <hazelcast.version>3.12.13</hazelcast.version>
                  </properties>
              </project>
              """,
            //language=xml
            """
              <project>
                  <groupId>com.example</groupId>
                  <artifactId>parent</artifactId>
                  <version>1.0</version>
                  <packaging>pom</packaging>
                  <modules>
                      <module>app</module>
                  </modules>
                  <properties>
                      <hazelcast.version>5.3.8</hazelcast.version>
                  </properties>
              </project>
              """
          ),
          mavenProject("app",
            usesHazelcast(),
            pomXml(
              //language=xml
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
                            <artifactId>hazelcast-client</artifactId>
                            <version>${hazelcast.version}</version>
                        </dependency>
                    </dependencies>
                </project>
                """,
              //language=xml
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
                            <artifactId>hazelcast</artifactId>
                            <version>${hazelcast.version}</version>
                        </dependency>
                    </dependencies>
                </project>
                """
            )
          )
        );
    }

    @Test
    void webSessionsShareTheVersionProperty() {
        rewriteRun(
          spec -> spec.parser(JavaParser.fromJavaVersion().classpathFromResources(new InMemoryExecutionContext(), "hazelcast-3")),
          mavenProject("app",
            usesHazelcast(),
            pomXml(
              //language=xml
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
                            <artifactId>hazelcast-spring</artifactId>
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
              //language=xml
              """
                <project>
                    <groupId>com.example</groupId>
                    <artifactId>app</artifactId>
                    <version>1.0</version>
                    <properties>
                        <hazelcast.version>5.3.8</hazelcast.version>
                    </properties>
                    <dependencies>
                        <dependency>
                            <groupId>com.hazelcast</groupId>
                            <artifactId>hazelcast</artifactId>
                            <version>${hazelcast.version}</version>
                        </dependency>
                        <dependency>
                            <groupId>com.hazelcast</groupId>
                            <artifactId>hazelcast-spring</artifactId>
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
          )
        );
    }

    private static SourceSpecs usesHazelcast() {
        return srcMainJava(
          version(
            //language=java
            java(
              """
                import com.hazelcast.config.Config;

                class App {
                    Config config;
                }
                """
            ),
            8)
        );
    }
}
