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

import static org.openrewrite.test.SourceSpecs.text;

class MigrateModuleRequiresTest implements RewriteTest {

    @Override
    public void defaults(RecipeSpec spec) {
        spec.recipe(new MigrateModuleRequires());
    }

    @DocumentExample
    @Test
    void automaticModuleNameOfTheJar() {
        rewriteRun(
          text(
            """
              module erp.library {
                  requires hazelcast;
                  requires json;

                  exports com.example.cache;
              }
              """,
            """
              module erp.library {
                  requires com.hazelcast.core;
                  requires json;

                  exports com.example.cache;
              }
              """,
            spec -> spec.path("src/main/java/module-info.java")
          )
        );
    }

    @Test
    void memberAndClientBecomeOneModule() {
        rewriteRun(
          text(
            """
              module app {
                  requires transitive com.hazelcast.core;
                  requires com.hazelcast.client;
                  requires java.sql;
              }
              """,
            """
              module app {
                  requires transitive com.hazelcast.core;
                  requires java.sql;
              }
              """,
            spec -> spec.path("src/main/java/module-info.java")
          )
        );
    }

    @Nested
    class NoChange {
        @Test
        void otherFilesAndModules() {
            rewriteRun(
              text(
                """
                  requires hazelcast;
                  """,
                spec -> spec.path("notes.txt")
              ),
              text(
                """
                  module app {
                      requires hazelcast.spring;
                      requires com.hazelcast.core;
                  }
                  """,
                spec -> spec.path("src/main/java/module-info.java")
              )
            );
        }
    }
}
