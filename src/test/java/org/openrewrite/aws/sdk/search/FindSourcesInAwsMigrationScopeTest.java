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
package org.openrewrite.aws.sdk.search;

import org.junit.jupiter.api.Test;
import org.openrewrite.DocumentExample;
import org.openrewrite.InMemoryExecutionContext;
import org.openrewrite.java.JavaParser;
import org.openrewrite.aws.sdk.AwsMigrationScope;
import org.openrewrite.maven.MavenExecutionContextView;
import org.openrewrite.maven.MavenParser;
import org.openrewrite.maven.tree.Dependency;
import org.openrewrite.maven.tree.GroupArtifactVersion;
import org.openrewrite.maven.tree.MavenResolutionResult;
import org.openrewrite.maven.tree.ResolvedDependency;
import org.openrewrite.maven.tree.ResolvedGroupArtifactVersion;
import org.openrewrite.maven.tree.Scope;
import org.openrewrite.xml.tree.Xml;
import org.openrewrite.test.RecipeSpec;
import org.openrewrite.test.RewriteTest;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

import static org.openrewrite.java.Assertions.java;
import static org.openrewrite.java.Assertions.mavenProject;
import static org.openrewrite.java.Assertions.srcMainJava;
import static org.openrewrite.maven.Assertions.pomXml;

class FindSourcesInAwsMigrationScopeTest implements RewriteTest {

    private static final String DYNAMODB_POM = """
           <project>
               <modelVersion>4.0.0</modelVersion>
               <groupId>com.example</groupId>
               <artifactId>%s</artifactId>
               <version>1.0.0</version>
               <dependencies>
                   <dependency>
                       <groupId>com.amazonaws</groupId>
                       <artifactId>aws-java-sdk-dynamodb</artifactId>
                       <version>1.12.782</version>
                   </dependency>
               </dependencies>
           </project>
           """;

    @Override
    public void defaults(RecipeSpec spec) {
        spec.parser(JavaParser.fromJavaVersion()
               .classpathFromResources(new InMemoryExecutionContext(), "aws-java-sdk-core", "aws-java-sdk-dynamodb"));
    }

    @Test
    void contextAwareScanUsesUpdatedModelAndLegacyOverloadKeepsMarkerBehavior() {
        var ctx = new InMemoryExecutionContext();
        Xml.Document pom = (Xml.Document) MavenParser.builder().build().parse(ctx, """
               <project>
                   <modelVersion>4.0.0</modelVersion>
                   <groupId>com.example</groupId>
                   <artifactId>app</artifactId>
                   <version>1</version>
               </project>
               """).findFirst().orElseThrow();
        MavenResolutionResult marker = pom.getMarkers().findFirst(MavenResolutionResult.class).orElseThrow();
        ResolvedDependency dependency = ResolvedDependency.builder()
               .gav(new ResolvedGroupArtifactVersion(null, "com.amazonaws", "aws-java-sdk-core", "1.12.782", null))
               .requested(Dependency.builder()
                      .gav(new GroupArtifactVersion("com.amazonaws", "aws-java-sdk-core", "1.12.782")).build())
               .type("jar").build();
        MavenExecutionContextView.view(ctx).updateResolutionResult(marker,
               marker.withDependencies(Map.of(Scope.Compile, List.of(dependency))));
        var current = AwsMigrationScope.of(List.of("com.amazonaws:aws-java-sdk-core"), null);
        var legacy = AwsMigrationScope.of(List.of("com.amazonaws:aws-java-sdk-core"), null);

        current.scan(pom, ctx);
        legacy.scan(pom);

        assertThat(current.includesModuleOf(pom.getSourcePath())).isTrue();
        assertThat(legacy.includesModuleOf(pom.getSourcePath())).isFalse();
        assertThat(pom.getMarkers().findFirst(MavenResolutionResult.class)).containsSame(marker);
    }

    @DocumentExample
    @Test
    void onlySourcesUsingTheTypesOfMatchingModules() {
        rewriteRun(
               spec -> spec.recipe(new FindSourcesInAwsMigrationScope(
                      List.of("com.amazonaws:aws-java-sdk-dynamodb using com.amazonaws.services.dynamodbv2..*"), null)),
               mavenProject("ddb",
                      // with `using`, a build file is never one of the sources that use the types
                      pomXml(DYNAMODB_POM.formatted("ddb")),
                      srcMainJava(
                             //language=java
                             java(
                                    """
                                           import com.amazonaws.services.dynamodbv2.AmazonDynamoDB;
                                           class Orders {
                                               AmazonDynamoDB client;
                                           }
                                           """,
                                    """
                                           /*~~>*/import com.amazonaws.services.dynamodbv2.AmazonDynamoDB;
                                           class Orders {
                                               AmazonDynamoDB client;
                                           }
                                           """
                             ),
                             //language=java
                             java(
                                    """
                                           class Unrelated {
                                           }
                                           """
                             )
                      )
               ),
               mavenProject("other",
                      //language=xml
                      pomXml(
                             """
                                    <project>
                                        <modelVersion>4.0.0</modelVersion>
                                        <groupId>com.example</groupId>
                                        <artifactId>other</artifactId>
                                        <version>1.0.0</version>
                                    </project>
                                    """
                      ),
                      srcMainJava(
                             //language=java
                             java(
                                    """
                                           import com.amazonaws.services.dynamodbv2.AmazonDynamoDB;
                                           class Elsewhere {
                                               AmazonDynamoDB client;
                                           }
                                           """
                             )
                      )
               )
        );
    }

    @Test
    void exceptModulesWinOverOnly() {
        var dynamoDb = List.of("com.amazonaws:aws-java-sdk-dynamodb");
        rewriteRun(
               spec -> spec.recipe(new FindSourcesInAwsMigrationScope(dynamoDb, List.of("com.amazonaws:aws-java-sdk-core:1.x"))),
               mavenProject("ddb",
                      pomXml(DYNAMODB_POM.formatted("ddb")),
                      srcMainJava(
                             //language=java
                             java(
                                    """
                                           class Orders {
                                           }
                                           """
                             )
                      )
               )
        );
    }
}
