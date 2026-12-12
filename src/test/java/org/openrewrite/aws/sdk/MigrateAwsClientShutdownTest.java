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

import static org.openrewrite.java.Assertions.java;

class MigrateAwsClientShutdownTest implements RewriteTest {

    @Override
    public void defaults(RecipeSpec spec) {
        spec.recipes(AwsTestRecipes.fromResources("org.openrewrite.aws.sdk.AwsSdkJavaV1ToV2Safe"), new MigrateAwsClientShutdown())
          .parser(JavaParser.fromJavaVersion().classpathFromResources(new InMemoryExecutionContext(),
            "aws-java-sdk-core",
            "aws-java-sdk-dynamodb",
            "aws-java-sdk-sqs"));
    }

    @DocumentExample
    @Test
    void shutdownOfEveryClientBecomesClose() {
        rewriteRun(
          //language=java
          java(
            """
              import com.amazonaws.services.dynamodbv2.AmazonDynamoDB;
              import com.amazonaws.services.dynamodbv2.AmazonDynamoDBAsync;
              import com.amazonaws.services.sqs.AmazonSQSClient;

              class Clients {
                  private AmazonDynamoDB dynamo;
                  private AmazonDynamoDBAsync dynamoAsync;
                  private AmazonSQSClient sqs;

                  void stop() {
                      if (this.dynamo != null) {
                          this.dynamo.shutdown();
                      }
                      dynamoAsync.shutdown();
                      sqs.shutdown();
                  }
              }
              """,
            """
              import software.amazon.awssdk.services.dynamodb.DynamoDbAsyncClient;
              import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
              import software.amazon.awssdk.services.sqs.SqsClient;

              class Clients {
                  private DynamoDbClient dynamo;
                  private DynamoDbAsyncClient dynamoAsync;
                  private SqsClient sqs;

                  void stop() {
                      if (this.dynamo != null) {
                          this.dynamo.close();
                      }
                      dynamoAsync.close();
                      sqs.close();
                  }
              }
              """
          )
        );
    }

    @Test
    void otherShutdownMethodsKept() {
        rewriteRun(
          spec -> spec.recipe(new MigrateAwsClientShutdown()),
          //language=java
          java(
            """
              import java.util.concurrent.ExecutorService;

              class Pool {
                  void stop(ExecutorService executor) {
                      executor.shutdown();
                  }
              }
              """
          )
        );
    }
}
