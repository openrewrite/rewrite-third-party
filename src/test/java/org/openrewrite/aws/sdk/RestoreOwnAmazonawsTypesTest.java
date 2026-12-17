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
import org.openrewrite.InMemoryExecutionContext;
import org.openrewrite.java.JavaParser;
import org.openrewrite.test.RecipeQualityValidation;
import org.openrewrite.test.RecipeSpec;
import org.openrewrite.test.RewriteTest;
import org.openrewrite.test.TypeValidation;

import static org.openrewrite.java.Assertions.java;

class RestoreOwnAmazonawsTypesTest implements RewriteTest {

    @Override
    public void defaults(RecipeSpec spec) {
        spec.recipes(AwsTestRecipes.fromResources("org.openrewrite.aws.sdk.AwsSdkJavaV1ToV2Safe"), new RestoreOwnAmazonawsTypes())
          .parser(JavaParser.fromJavaVersion().classpathFromResources(new InMemoryExecutionContext(),
            "aws-java-sdk-core",
            "aws-java-sdk-sqs"));
    }

    @Test
    void ownClassesKeptBesideMigratedV1Types() {
        rewriteRun(
          // AWS's v2-migration leaves the `Region` it adds untyped
          spec -> spec.recipeQualityValidation(RecipeQualityValidation.builder().types(TypeValidation.none()).build()),
          //language=java
          java(
            """
              package com.amazonaws.services.sqs.helpers;

              public class AmazonSQSQueueHelper {
                  public AmazonSQSQueueHelper() {
                  }
              }
              """
          ),
          //language=java
          java(
            """
              package com.acme;

              import com.amazonaws.services.sqs.AmazonSQS;
              import com.amazonaws.services.sqs.AmazonSQSClientBuilder;
              import com.amazonaws.services.sqs.helpers.AmazonSQSQueueHelper;

              class Queues {
                  AmazonSQSQueueHelper helper = new AmazonSQSQueueHelper();

                  AmazonSQS sqs() {
                      return AmazonSQSClientBuilder.standard().withRegion("us-east-1").build();
                  }
              }
              """,
            """
              package com.acme;

              import com.amazonaws.services.sqs.helpers.AmazonSQSQueueHelper;
              import software.amazon.awssdk.regions.Region;
              import software.amazon.awssdk.services.sqs.SqsClient;

              class Queues {
                  AmazonSQSQueueHelper helper = new AmazonSQSQueueHelper();

                  SqsClient sqs() {
                      return SqsClient.builder().region(Region.of("us-east-1")).build();
                  }
              }
              """
          )
        );
    }

    @Test
    void ownClassUsingV1KeepsItsNameAndConstructor() {
        rewriteRun(
          // AWS's v2-migration leaves the `Region` it adds untyped
          spec -> spec.recipeQualityValidation(RecipeQualityValidation.builder().types(TypeValidation.none()).build()),
          //language=java
          java(
            """
              package com.amazonaws.services.sqs.helpers;

              import com.amazonaws.services.sqs.AmazonSQS;

              public class AmazonSQSQueueHelper {
                  private final AmazonSQS sqs;

                  public AmazonSQSQueueHelper(AmazonSQS sqs) {
                      this.sqs = sqs;
                  }
              }
              """,
            """
              package com.amazonaws.services.sqs.helpers;

              import software.amazon.awssdk.services.sqs.SqsClient;

              public class AmazonSQSQueueHelper {
                  private final SqsClient sqs;

                  public AmazonSQSQueueHelper(SqsClient sqs) {
                      this.sqs = sqs;
                  }
              }
              """
          )
        );
    }

    @Test
    void ownBaseClassAndItsSubclassKeepTheirNames() {
        rewriteRun(
          spec -> spec.recipeQualityValidation(RecipeQualityValidation.builder().types(TypeValidation.none()).build()),
          //language=java
          java(
            """
              package com.amazonaws.services.dynamodbv2.streamsadapter.ddblocal;

              import com.amazonaws.services.sqs.AmazonSQS;

              public abstract class DynamoDBStreamsLocalTestBase {
                  protected AmazonSQS sqs;
              }
              """,
            """
              package com.amazonaws.services.dynamodbv2.streamsadapter.ddblocal;

              import software.amazon.awssdk.services.sqs.SqsClient;

              public abstract class DynamoDBStreamsLocalTestBase {
                  protected SqsClient sqs;
              }
              """
          ),
          //language=java
          java(
            """
              package com.amazonaws.services.dynamodbv2.streamsadapter.ddblocal;

              import com.amazonaws.services.sqs.AmazonSQS;

              public class DynamoDBStreamsKinesisAdapterIntegrationTest extends DynamoDBStreamsLocalTestBase {
                  AmazonSQS other;
              }
              """,
            """
              package com.amazonaws.services.dynamodbv2.streamsadapter.ddblocal;

              import software.amazon.awssdk.services.sqs.SqsClient;

              public class DynamoDBStreamsKinesisAdapterIntegrationTest extends DynamoDBStreamsLocalTestBase {
                  SqsClient other;
              }
              """
          )
        );
    }

    @Test
    void typeGeneratedIntoAnOwnPackageAfterTheScanKeepsItsName() {
        rewriteRun(
          // The helper a recipe generates in the run is not there when the recipes scan, so it is on the classpath here
          // under the name AWS's type change gives it
          spec -> spec.recipe(new RestoreOwnAmazonawsTypes())
            .parser(JavaParser.fromJavaVersion().dependsOn(
              //language=java
              """
                package software.amazon.awssdk.services.dynamodb.streamsadapter.ddblocal;
                public class DynamoDbLocalServer {
                    public void start() {}
                }
                """)),
          //language=java
          java(
            """
              package com.amazonaws.services.dynamodbv2.streamsadapter.ddblocal;

              import software.amazon.awssdk.services.dynamodb.streamsadapter.ddblocal.DynamoDbLocalServer;

              public abstract class DynamoDBStreamsLocalTestBase {
                  protected DynamoDbLocalServer server;

                  public void setup() {
                      server.start();
                  }
              }
              """,
            """
              package com.amazonaws.services.dynamodbv2.streamsadapter.ddblocal;

              public abstract class DynamoDBStreamsLocalTestBase {
                  protected DynamoDbLocalServer server;

                  public void setup() {
                      server.start();
                  }
              }
              """
          )
        );
    }

    @Test
    void typesOfAPackageTheRepositoryAlsoUsesFromTheSdkAreLeftAlone() {
        rewriteRun(
          spec -> spec.recipe(new RestoreOwnAmazonawsTypes())
            .parser(JavaParser.fromJavaVersion()
              .classpathFromResources(new InMemoryExecutionContext(), "aws-java-sdk-core", "aws-java-sdk-sqs")
              .dependsOn(
                //language=java
                """
                  package software.amazon.awssdk.services.sqs;
                  public interface SqsClient {}
                  """)),
          //language=java
          java(
            """
              package com.amazonaws.services.sqs;

              import software.amazon.awssdk.services.sqs.SqsClient;

              public class QueueSupport {
                  AmazonSQS legacy;
                  SqsClient client;
              }
              """
          )
        );
    }
}
