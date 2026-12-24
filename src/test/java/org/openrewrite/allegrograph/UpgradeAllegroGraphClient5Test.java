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
package org.openrewrite.allegrograph;

import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.openrewrite.DocumentExample;
import org.openrewrite.InMemoryExecutionContext;
import org.openrewrite.Tree;
import org.openrewrite.java.JavaParser;
import org.openrewrite.marker.BuildTool;
import org.openrewrite.test.RecipeSpec;
import org.openrewrite.test.RewriteTest;
import org.openrewrite.test.SourceSpecs;

import java.util.Arrays;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.openrewrite.java.Assertions.java;
import static org.openrewrite.java.Assertions.mavenProject;
import static org.openrewrite.maven.Assertions.pomXml;
import static org.openrewrite.properties.Assertions.properties;
import static org.openrewrite.test.SourceSpecs.other;
import static org.openrewrite.test.SourceSpecs.text;

class UpgradeAllegroGraphClient5Test implements RewriteTest {

    @Override
    public void defaults(RecipeSpec spec) {
        spec.recipeFromResources("org.openrewrite.allegrograph.UpgradeAllegroGraphClient_5")
               .parser(JavaParser.fromJavaVersion().classpathFromResources(new InMemoryExecutionContext(),
                      "agraph-java-client",
                      "rdf4j-model",
                      "rdf4j-query",
                      "rdf4j-repository-api",
                      "rdf4j-util",
                      "jena-core"));
    }

    private static SourceSpecs clientProject(SourceSpecs... sources) {
        SourceSpecs pom = pomXml(
               //language=xml
               """
                      <project>
                          <modelVersion>4.0.0</modelVersion>
                          <groupId>com.example</groupId>
                          <artifactId>demo</artifactId>
                          <version>1.0.0</version>
                          <dependencies>
                              <dependency>
                                  <groupId>com.franz</groupId>
                                  <artifactId>agraph-java-client</artifactId>
                                  <version>3.0.0</version>
                              </dependency>
                          </dependencies>
                      </project>
                      """,
               spec -> spec.after(actual -> actual)
        );
        return mavenProject("demo", Stream.concat(Stream.of(pom), Arrays.stream(sources)).toArray(SourceSpecs[]::new));
    }

    @DocumentExample
    @Test
    void migrateRepositorySetup() {
        rewriteRun(
               clientProject(
                      //language=java
                      java(
                             """
                                    import com.franz.agraph.repository.AGCatalog;
                                    import com.franz.agraph.repository.AGRepository;
                                    import com.franz.agraph.repository.AGServer;
                                    import org.eclipse.rdf4j.OpenRDFException;
                                    import org.eclipse.rdf4j.model.URI;
                                    import org.eclipse.rdf4j.model.ValueFactory;
                                    import org.eclipse.rdf4j.model.impl.ValueFactoryImpl;

                                    class Store {
                                        private final ValueFactory vf = new ValueFactoryImpl();

                                        URI open() throws OpenRDFException {
                                            AGServer server = new AGServer("http://localhost:10035", "test", "xyzzy");
                                            AGCatalog catalog = server.getCatalog();
                                            AGRepository repository = catalog.createRepository("repo");
                                            repository.initialize();
                                            return vf.createURI("http://example.org/a");
                                        }
                                    }
                                    """,
                             """
                                    import com.franz.agraph.repository.AGCatalog;
                                    import com.franz.agraph.repository.AGRepository;
                                    import com.franz.agraph.repository.AGServer;
                                    import org.eclipse.rdf4j.common.exception.RDF4JException;
                                    import org.eclipse.rdf4j.model.IRI;
                                    import org.eclipse.rdf4j.model.ValueFactory;
                                    import org.eclipse.rdf4j.model.impl.SimpleValueFactory;

                                    class Store {
                                        private final ValueFactory vf = SimpleValueFactory.getInstance();

                                        IRI open() throws RDF4JException {
                                            AGServer server = new AGServer("http://localhost:10035", "test", "xyzzy");
                                            AGCatalog catalog = server.getCatalog();
                                            AGRepository repository = catalog.createRepository("repo");
                                            repository.init();
                                            return vf.createIRI("http://example.org/a");
                                        }
                                    }
                                    """
                      )
               )
        );
    }

    @Test
    void staticValueFactoryAndRelocatedTypes() {
        rewriteRun(
               clientProject(
                      //language=java
                      java(
                             """
                                    import org.eclipse.rdf4j.RDF4JException;
                                    import org.eclipse.rdf4j.model.IRI;
                                    import org.eclipse.rdf4j.model.impl.ValueFactoryImpl;
                                    import org.eclipse.rdf4j.model.vocabulary.XMLSchema;
                                    import org.eclipse.rdf4j.query.impl.DatasetImpl;

                                    class Queries {
                                        IRI type() {
                                            try {
                                                DatasetImpl dataset = new DatasetImpl();
                                                ValueFactoryImpl.getInstance();
                                                return XMLSchema.STRING;
                                            } catch (RDF4JException e) {
                                                return null;
                                            }
                                        }
                                    }
                                    """,
                             """
                                    import org.eclipse.rdf4j.common.exception.RDF4JException;
                                    import org.eclipse.rdf4j.model.IRI;
                                    import org.eclipse.rdf4j.model.impl.SimpleValueFactory;
                                    import org.eclipse.rdf4j.model.vocabulary.XSD;
                                    import org.eclipse.rdf4j.query.impl.SimpleDataset;

                                    class Queries {
                                        IRI type() {
                                            try {
                                                SimpleDataset dataset = new SimpleDataset();
                                                SimpleValueFactory.getInstance();
                                                return XSD.STRING;
                                            } catch (RDF4JException e) {
                                                return null;
                                            }
                                        }
                                    }
                                    """
                      )
               )
        );
    }

    @Test
    void dropIterationExceptionTypeArgument() {
        rewriteRun(
               clientProject(
                      //language=java
                      java(
                             """
                                    import org.eclipse.rdf4j.common.iteration.CloseableIteration;
                                    import org.eclipse.rdf4j.common.iteration.Iteration;
                                    import org.eclipse.rdf4j.model.Statement;
                                    import org.eclipse.rdf4j.repository.RepositoryException;

                                    class Rows {
                                        void print(CloseableIteration<? extends Statement, RepositoryException> rows, Iteration<Statement, Exception> more) {
                                        }
                                    }
                                    """,
                             """
                                    import org.eclipse.rdf4j.common.iteration.CloseableIteration;
                                    import org.eclipse.rdf4j.model.Statement;

                                    class Rows {
                                        void print(CloseableIteration<? extends Statement> rows, CloseableIteration<Statement> more) {
                                        }
                                    }
                                    """
                      )
               )
        );
    }

    @Test
    void relocateJenaMakers() {
        rewriteRun(
               clientProject(
                      //language=java
                      java(
                             """
                                    import com.franz.agraph.jena.AGGraphMaker;
                                    import org.apache.jena.graph.GraphMaker;

                                    class Graphs {
                                        GraphMaker maker(AGGraphMaker maker) {
                                            return maker;
                                        }
                                    }
                                    """,
                             """
                                    import com.franz.agraph.jena.AGGraphMaker;
                                    import org.apache.jena.ontology.models.GraphMaker;

                                    class Graphs {
                                        GraphMaker maker(AGGraphMaker maker) {
                                            return maker;
                                        }
                                    }
                                    """
                      )
               )
        );
    }

    @Test
    void upgradeClientDependency() {
        rewriteRun(
               mavenProject("demo",
                      //language=xml
                      pomXml(
                             """
                                    <project>
                                        <modelVersion>4.0.0</modelVersion>
                                        <groupId>com.example</groupId>
                                        <artifactId>demo</artifactId>
                                        <version>1.0.0</version>
                                        <properties>
                                            <java.version>1.8</java.version>
                                        </properties>
                                        <dependencies>
                                            <dependency>
                                                <groupId>com.franz</groupId>
                                                <artifactId>agraph-java-client</artifactId>
                                                <version>3.0.0</version>
                                            </dependency>
                                        </dependencies>
                                    </project>
                                    """,
                             spec -> spec.after(actual -> assertThat(actual)
                                    .containsPattern("<artifactId>agraph-java-client</artifactId>\\s*<version>5\\.0\\.\\d+</version>")
                                    .contains("<java.version>21</java.version>")
                                    .actual())
                      )
               )
        );
    }

    @Test
    void upgradeMavenWrapperForTheNewerCompilerPlugin() {
        rewriteRun(
               spec -> spec.allSources(source -> source.markers(new BuildTool(Tree.randomId(), BuildTool.Type.Maven, "3.6.1"))),
               clientProject(
                      properties(
                             """
                                    distributionUrl=https://repo.maven.apache.org/maven2/org/apache/maven/apache-maven/3.6.1/apache-maven-3.6.1-bin.zip
                                    wrapperUrl=https://repo.maven.apache.org/maven2/io/takari/maven-wrapper/0.5.4/maven-wrapper-0.5.4.jar
                                    """,
                             spec -> spec.path(".mvn/wrapper/maven-wrapper.properties")
                                    .after(actual -> assertThat(actual)
                                           .containsPattern("apache-maven/3\\.9\\.\\d+/apache-maven-3\\.9\\.\\d+-bin\\.zip")
                                           .actual())
                      ),
                      text("", spec -> spec.path("mvnw").noTrim().after(actual -> actual)),
                      text("", spec -> spec.path("mvnw.cmd").noTrim().after(actual -> actual)),
                      other("", spec -> spec.path(".mvn/wrapper/maven-wrapper.jar").after(actual -> actual))
               )
        );
    }

    @Nested
    class NoChange {
        @Test
        void keepAnonymousValueFactorySubclass() {
            rewriteRun(
                   spec -> spec.recipe(new ReplaceValueFactoryImplConstructor()),
                   //language=java
                   java(
                          """
                                 import org.eclipse.rdf4j.model.impl.ValueFactoryImpl;

                                 class Factories {
                                     Object vf = new ValueFactoryImpl() {
                                     };
                                 }
                                 """
                   )
            );
        }

        @Test
        void leaveProjectsWithoutTheClientAlone() {
            rewriteRun(
                   mavenProject("demo",
                          //language=xml
                          pomXml(
                                 """
                                        <project>
                                            <modelVersion>4.0.0</modelVersion>
                                            <groupId>com.example</groupId>
                                            <artifactId>demo</artifactId>
                                            <version>1.0.0</version>
                                            <properties>
                                                <java.version>1.8</java.version>
                                            </properties>
                                        </project>
                                        """
                          ),
                          properties(
                                 """
                                        distributionUrl=https://repo.maven.apache.org/maven2/org/apache/maven/apache-maven/3.6.1/apache-maven-3.6.1-bin.zip
                                        """,
                                 spec -> spec.path(".mvn/wrapper/maven-wrapper.properties")
                          )
                   )
            );
        }
    }
}
