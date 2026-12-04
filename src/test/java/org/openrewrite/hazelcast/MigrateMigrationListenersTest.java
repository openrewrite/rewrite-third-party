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

import static org.openrewrite.java.Assertions.java;

class MigrateMigrationListenersTest implements RewriteTest {

    @Override
    public void defaults(RecipeSpec spec) {
        spec.recipe(new MigrateMigrationListeners())
          .parser(JavaParser.fromJavaVersion()
            .classpathFromResources(new InMemoryExecutionContext(), "hazelcast-3"))
          .afterTypeValidationOptions(TypeValidation.none());
    }

    @DocumentExample
    @Test
    void anonymousListener() {
        rewriteRun(
          //language=java
          java(
            """
              import com.hazelcast.core.HazelcastInstance;
              import com.hazelcast.core.MigrationEvent;
              import com.hazelcast.core.MigrationListener;

              class Migrations {
                  void watch(HazelcastInstance hz) {
                      hz.getPartitionService().addMigrationListener(new MigrationListener() {
                          @Override
                          public void migrationStarted(MigrationEvent migrationEvent) {
                          }

                          @Override
                          public void migrationCompleted(MigrationEvent migrationEvent) {
                              System.out.println(migrationEvent.getPartitionId());
                          }

                          @Override
                          public void migrationFailed(MigrationEvent migrationEvent) {
                          }
                      });
                  }
              }
              """,
            """
              import com.hazelcast.core.HazelcastInstance;
              import com.hazelcast.core.MigrationEvent;
              import com.hazelcast.core.MigrationListener;
              import com.hazelcast.partition.MigrationState;

              class Migrations {
                  void watch(HazelcastInstance hz) {
                      hz.getPartitionService().addMigrationListener(new MigrationListener() {
                          @Override
                          public void migrationStarted(MigrationState migrationEvent) {
                          }

                          @Override
                          public void replicaMigrationCompleted(MigrationEvent migrationEvent) {
                              System.out.println(migrationEvent.getPartitionId());
                          }

                          @Override
                          public void replicaMigrationFailed(MigrationEvent migrationEvent) {
                          }

                          @Override
                          public void migrationFinished(MigrationState state) {
                          }
                      });
                  }
              }
              """
          )
        );
    }
}
