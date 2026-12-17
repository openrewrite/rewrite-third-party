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
package org.openrewrite.aws.sdk;

import org.junit.jupiter.api.Test;
import org.openrewrite.DocumentExample;
import org.openrewrite.InMemoryExecutionContext;
import org.openrewrite.java.JavaParser;
import org.openrewrite.test.RecipeSpec;
import org.openrewrite.test.RewriteTest;

import java.util.Arrays;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.openrewrite.java.Assertions.java;
import static org.openrewrite.java.Assertions.mavenProject;
import static org.openrewrite.java.Assertions.srcMainJava;
import static org.openrewrite.maven.Assertions.pomXml;

/**
 * The DynamoDB Lock Client shares SDK v1's {@code com.amazonaws.services.dynamodbv2} package, and keeps its class names in
 * its SDK v2 releases (1.2.0 on). The stubs below have the shape of each line's API.
 */
class MigrateDynamoDbLockClientTest implements RewriteTest {

    //language=java
    private static final String[] LOCK_CLIENT_ON_SDK_V2 = {
      """
        package com.amazonaws.services.dynamodbv2;
        import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
        import java.util.concurrent.TimeUnit;
        public class AmazonDynamoDBLockClientOptions {
            public static AmazonDynamoDBLockClientOptionsBuilder builder(DynamoDbClient dynamoDB, String tableName) { return null; }
            public static class AmazonDynamoDBLockClientOptionsBuilder {
                public AmazonDynamoDBLockClientOptionsBuilder withPartitionKeyName(String partitionKeyName) { return this; }
                public AmazonDynamoDBLockClientOptionsBuilder withLeaseDuration(Long leaseDuration) { return this; }
                public AmazonDynamoDBLockClientOptionsBuilder withTimeUnit(TimeUnit timeUnit) { return this; }
                public AmazonDynamoDBLockClientOptions build() { return null; }
            }
        }
        """,
      """
        package com.amazonaws.services.dynamodbv2;
        public class AmazonDynamoDBLockClient {
            public AmazonDynamoDBLockClient(AmazonDynamoDBLockClientOptions options) {}
            public LockItem acquireLock(AcquireLockOptions options) throws InterruptedException { return null; }
            public boolean releaseLock(ReleaseLockOptions options) { return true; }
        }
        """,
      """
        package com.amazonaws.services.dynamodbv2;
        public class AcquireLockOptions {
            public static AcquireLockOptionsBuilder builder(String partitionKey) { return null; }
            public static class AcquireLockOptionsBuilder {
                public AcquireLockOptionsBuilder withAcquireReleasedLocksConsistently(boolean consistently) { return this; }
                public AcquireLockOptions build() { return null; }
            }
        }
        """,
      """
        package com.amazonaws.services.dynamodbv2;
        public class ReleaseLockOptions {
            public static ReleaseLockOptionsBuilder builder(LockItem lockItem) { return null; }
            public static class ReleaseLockOptionsBuilder {
                public ReleaseLockOptionsBuilder withBestEffort(Boolean bestEffort) { return this; }
                public ReleaseLockOptions build() { return null; }
            }
        }
        """,
      """
        package com.amazonaws.services.dynamodbv2;
        public class LockItem {
            public String getPartitionKey() { return null; }
        }
        """,
      """
        package com.amazonaws.services.dynamodbv2.model;
        public class LockNotGrantedException extends RuntimeException {}
        """
    };

    //language=java
    private static final String[] LOCK_CLIENT_ON_SDK_V1 = {
      """
        package com.amazonaws.services.dynamodbv2;
        import java.util.concurrent.TimeUnit;
        public class AmazonDynamoDBLockClientOptions {
            public static AmazonDynamoDBLockClientOptionsBuilder builder(AmazonDynamoDB dynamoDB, String tableName) { return null; }
            public static class AmazonDynamoDBLockClientOptionsBuilder {
                public AmazonDynamoDBLockClientOptionsBuilder withPartitionKeyName(String partitionKeyName) { return this; }
                public AmazonDynamoDBLockClientOptionsBuilder withLeaseDuration(Long leaseDuration) { return this; }
                public AmazonDynamoDBLockClientOptionsBuilder withTimeUnit(TimeUnit timeUnit) { return this; }
                public AmazonDynamoDBLockClientOptions build() { return null; }
            }
        }
        """,
      """
        package com.amazonaws.services.dynamodbv2;
        public class AmazonDynamoDBLockClient {
            public AmazonDynamoDBLockClient(AmazonDynamoDBLockClientOptions options) {}
            public LockItem acquireLock(AcquireLockOptions options) throws InterruptedException { return null; }
            public boolean releaseLock(ReleaseLockOptions options) { return true; }
        }
        """,
      """
        package com.amazonaws.services.dynamodbv2;
        import com.amazonaws.metrics.RequestMetricCollector;
        public class AcquireLockOptions {
            public static AcquireLockOptionsBuilder builder(String partitionKey) { return null; }
            public static class AcquireLockOptionsBuilder {
                public AcquireLockOptionsBuilder withRequestMetricCollector(RequestMetricCollector collector) { return this; }
                public AcquireLockOptions build() { return null; }
            }
        }
        """,
      """
        package com.amazonaws.services.dynamodbv2;
        import com.amazonaws.metrics.RequestMetricCollector;
        public class ReleaseLockOptions {
            public static ReleaseLockOptionsBuilder builder(LockItem lockItem) { return null; }
            public static class ReleaseLockOptionsBuilder {
                public ReleaseLockOptionsBuilder withBestEffort(Boolean bestEffort) { return this; }
                public ReleaseLockOptionsBuilder withRequestMetricCollector(RequestMetricCollector collector) { return this; }
                public ReleaseLockOptions build() { return null; }
            }
        }
        """,
      """
        package com.amazonaws.services.dynamodbv2;
        public class LockItem {
            public String getPartitionKey() { return null; }
        }
        """
    };

    @Override
    public void defaults(RecipeSpec spec) {
        spec.recipeFromResources("org.openrewrite.aws.sdk.MigrateAwsSdkV1ToV2");
    }

    private static JavaParser.Builder<?, ?> parser(String... lockClient) {
        return JavaParser.fromJavaVersion()
          .classpathFromResources(new InMemoryExecutionContext(), "aws-java-sdk-core", "aws-java-sdk-dynamodb", "dynamodb", "sdk-core", "aws-core", "regions")
          .dependsOn(lockClient);
    }

    private static String pom(String lockClientVersion, String otherDependencies) {
        return """
          <project>
              <groupId>com.example</groupId>
              <artifactId>app</artifactId>
              <version>1.0</version>
              <dependencies>
                  <dependency>
                      <groupId>com.amazonaws</groupId>
                      <artifactId>dynamodb-lock-client</artifactId>
                      <version>%s</version>
                  </dependency>
          %s
              </dependencies>
          </project>
          """.formatted(lockClientVersion, otherDependencies);
    }

    @DocumentExample
    @Test
    void lockClientOnSdkV2KeepsItsNames() {
        rewriteRun(
          spec -> spec.parser(parser(LOCK_CLIENT_ON_SDK_V2)),
          mavenProject("app",
            pomXml(pom("1.2.0", """
                      <dependency>
                          <groupId>software.amazon.awssdk</groupId>
                          <artifactId>dynamodb</artifactId>
                          <version>2.25.0</version>
                      </dependency>
                      <dependency>
                          <groupId>com.amazonaws</groupId>
                          <artifactId>aws-java-sdk-s3</artifactId>
                          <version>1.12.700</version>
                      </dependency>
              """),
              spec -> spec.after(actual -> assertThat(actual)
                .contains("<artifactId>dynamodb-lock-client</artifactId>\n            <version>1.2.0</version>")
                .actual())),
            srcMainJava(
              //language=java
              java(
                """
                  import com.amazonaws.services.dynamodbv2.AcquireLockOptions;
                  import com.amazonaws.services.dynamodbv2.AmazonDynamoDBLockClient;
                  import com.amazonaws.services.dynamodbv2.AmazonDynamoDBLockClientOptions;
                  import com.amazonaws.services.dynamodbv2.LockItem;
                  import com.amazonaws.services.dynamodbv2.ReleaseLockOptions;
                  import software.amazon.awssdk.services.dynamodb.DynamoDbClient;

                  import java.util.concurrent.TimeUnit;

                  class Locks {
                      private final AmazonDynamoDBLockClient lockClient;

                      Locks(DynamoDbClient dynamoDb, String table) {
                          this.lockClient = new AmazonDynamoDBLockClient(
                                  AmazonDynamoDBLockClientOptions.builder(dynamoDb, table)
                                          .withPartitionKeyName("P")
                                          .withLeaseDuration(15L)
                                          .withTimeUnit(TimeUnit.SECONDS)
                                          .build());
                      }

                      void withLock(String key, Runnable task) throws InterruptedException {
                          LockItem lockItem = lockClient.acquireLock(AcquireLockOptions.builder(key)
                                  .withAcquireReleasedLocksConsistently(true)
                                  .build());
                          try {
                              task.run();
                          } finally {
                              lockClient.releaseLock(ReleaseLockOptions.builder(lockItem).withBestEffort(true).build());
                          }
                      }
                  }
                  """
              )
            )
          )
        );
    }

    @Test
    void lockClientOnSdkV2NextToSdkV1KeepsItsNames() {
        rewriteRun(
          spec -> spec.parser(parser(LOCK_CLIENT_ON_SDK_V2)),
          srcMainJava(
            //language=java
            java(
              """
                import com.amazonaws.services.dynamodbv2.AmazonDynamoDB;
                import com.amazonaws.services.dynamodbv2.AmazonDynamoDBClientBuilder;
                import com.amazonaws.services.dynamodbv2.AmazonDynamoDBLockClient;
                import com.amazonaws.services.dynamodbv2.AmazonDynamoDBLockClientOptions;
                import com.amazonaws.services.dynamodbv2.model.LockNotGrantedException;
                import software.amazon.awssdk.services.dynamodb.DynamoDbClient;

                class Locks {
                    AmazonDynamoDB legacy = AmazonDynamoDBClientBuilder.defaultClient();

                    AmazonDynamoDBLockClient lockClient(DynamoDbClient dynamoDb) {
                        try {
                            return new AmazonDynamoDBLockClient(AmazonDynamoDBLockClientOptions.builder(dynamoDb, "locks")
                                    .withPartitionKeyName("key")
                                    .build());
                        } catch (LockNotGrantedException e) {
                            throw e;
                        }
                    }
                }
                """,
              """
                import com.amazonaws.services.dynamodbv2.AmazonDynamoDBLockClient;
                import com.amazonaws.services.dynamodbv2.AmazonDynamoDBLockClientOptions;
                import com.amazonaws.services.dynamodbv2.model.LockNotGrantedException;
                import software.amazon.awssdk.services.dynamodb.DynamoDbClient;

                class Locks {
                    DynamoDbClient legacy = DynamoDbClient.create();

                    AmazonDynamoDBLockClient lockClient(DynamoDbClient dynamoDb) {
                        try {
                            return new AmazonDynamoDBLockClient(AmazonDynamoDBLockClientOptions.builder(dynamoDb, "locks")
                                    .withPartitionKeyName("key")
                                    .build());
                        } catch (LockNotGrantedException e) {
                            throw e;
                        }
                    }
                }
                """
            )
          )
        );
    }

    @Test
    void lockClientOnSdkV1MovesToItsSdkV2Release() {
        rewriteRun(
          spec -> spec.parser(parser(LOCK_CLIENT_ON_SDK_V1)),
          mavenProject("app",
            pomXml(pom("1.1.0", """
                      <dependency>
                          <groupId>com.amazonaws</groupId>
                          <artifactId>aws-java-sdk-dynamodb</artifactId>
                          <version>1.12.700</version>
                      </dependency>
              """),
              spec -> spec.after(actual -> assertThat(actual)
                .containsPattern("<artifactId>dynamodb-lock-client</artifactId>\\s*<version>1\\.([2-9]|\\d\\d)\\.\\d+</version>")
                .contains("<artifactId>dynamodb</artifactId>")
                .doesNotContain("aws-java-sdk-dynamodb")
                .actual())),
            srcMainJava(
              //language=java
              java(
                """
                  import com.amazonaws.metrics.RequestMetricCollector;
                  import com.amazonaws.services.dynamodbv2.AcquireLockOptions;
                  import com.amazonaws.services.dynamodbv2.AmazonDynamoDB;
                  import com.amazonaws.services.dynamodbv2.AmazonDynamoDBClientBuilder;
                  import com.amazonaws.services.dynamodbv2.AmazonDynamoDBLockClient;
                  import com.amazonaws.services.dynamodbv2.AmazonDynamoDBLockClientOptions;
                  import com.amazonaws.services.dynamodbv2.LockItem;
                  import com.amazonaws.services.dynamodbv2.ReleaseLockOptions;

                  import java.util.concurrent.TimeUnit;

                  class Locks {
                      private final AmazonDynamoDBLockClient lockClient;

                      Locks(String table) {
                          AmazonDynamoDB dynamoDb = AmazonDynamoDBClientBuilder.defaultClient();
                          this.lockClient = new AmazonDynamoDBLockClient(
                                  AmazonDynamoDBLockClientOptions.builder(dynamoDb, table)
                                          .withPartitionKeyName("P")
                                          .withTimeUnit(TimeUnit.SECONDS)
                                          .build());
                      }

                      void withLock(String key, Runnable task) throws InterruptedException {
                          LockItem lockItem = lockClient.acquireLock(AcquireLockOptions.builder(key)
                                  .withRequestMetricCollector(RequestMetricCollector.NONE)
                                  .build());
                          try {
                              task.run();
                          } finally {
                              lockClient.releaseLock(ReleaseLockOptions.builder(lockItem)
                                      .withBestEffort(true)
                                      .withRequestMetricCollector(RequestMetricCollector.NONE)
                                      .build());
                          }
                      }
                  }
                  """,
                """
                  import com.amazonaws.services.dynamodbv2.AcquireLockOptions;
                  import com.amazonaws.services.dynamodbv2.AmazonDynamoDBLockClient;
                  import com.amazonaws.services.dynamodbv2.AmazonDynamoDBLockClientOptions;
                  import com.amazonaws.services.dynamodbv2.LockItem;
                  import com.amazonaws.services.dynamodbv2.ReleaseLockOptions;
                  import software.amazon.awssdk.services.dynamodb.DynamoDbClient;

                  import java.util.concurrent.TimeUnit;

                  class Locks {
                      private final AmazonDynamoDBLockClient lockClient;

                      Locks(String table) {
                          DynamoDbClient dynamoDb = DynamoDbClient.create();
                          this.lockClient = new AmazonDynamoDBLockClient(
                                  AmazonDynamoDBLockClientOptions.builder(dynamoDb, table)
                                          .withPartitionKeyName("P")
                                          .withTimeUnit(TimeUnit.SECONDS)
                                          .build());
                      }

                      void withLock(String key, Runnable task) throws InterruptedException {
                          LockItem lockItem = lockClient.acquireLock(AcquireLockOptions.builder(key)
                                  .build());
                          try {
                              task.run();
                          } finally {
                              lockClient.releaseLock(ReleaseLockOptions.builder(lockItem)
                                      .withBestEffort(true)
                                      .build());
                          }
                      }
                  }
                  """
              )
            )
          )
        );
    }

    @Test
    void restoreWritesOutTheImportsThatStepsInBetweenFolded() {
        String[] shielded = Arrays.stream(LOCK_CLIENT_ON_SDK_V2)
          .map(stub -> stub.replace("package com.amazonaws.services.dynamodbv2", "package " + ShieldDynamoDbLockClient.SHIELD_PACKAGE))
          .toArray(String[]::new);
        rewriteRun(
          spec -> spec.recipe(new ShieldDynamoDbLockClient(true))
            .parser(parser(Stream.concat(Arrays.stream(LOCK_CLIENT_ON_SDK_V2), Arrays.stream(shielded)).toArray(String[]::new))),
          //language=java
          java(
            """
              import org.openrewrite.aws.sdk.shielded.dynamodblockclient.*;
              import software.amazon.awssdk.services.dynamodb.DynamoDbClient;

              class Locks {
                  private final AmazonDynamoDBLockClient lockClient;

                  Locks(DynamoDbClient dynamoDb) {
                      this.lockClient = new AmazonDynamoDBLockClient(AmazonDynamoDBLockClientOptions.builder(dynamoDb, "locks").build());
                  }

                  void withLock(String key) throws InterruptedException {
                      LockItem lockItem = lockClient.acquireLock(AcquireLockOptions.builder(key).build());
                      lockClient.releaseLock(ReleaseLockOptions.builder(lockItem).build());
                  }
              }
              """,
            """
              import com.amazonaws.services.dynamodbv2.AcquireLockOptions;
              import com.amazonaws.services.dynamodbv2.AmazonDynamoDBLockClient;
              import com.amazonaws.services.dynamodbv2.AmazonDynamoDBLockClientOptions;
              import com.amazonaws.services.dynamodbv2.LockItem;
              import com.amazonaws.services.dynamodbv2.ReleaseLockOptions;
              import software.amazon.awssdk.services.dynamodb.DynamoDbClient;

              class Locks {
                  private final AmazonDynamoDBLockClient lockClient;

                  Locks(DynamoDbClient dynamoDb) {
                      this.lockClient = new AmazonDynamoDBLockClient(AmazonDynamoDBLockClientOptions.builder(dynamoDb, "locks").build());
                  }

                  void withLock(String key) throws InterruptedException {
                      LockItem lockItem = lockClient.acquireLock(AcquireLockOptions.builder(key).build());
                      lockClient.releaseLock(ReleaseLockOptions.builder(lockItem).build());
                  }
              }
              """
          )
        );
    }
}
