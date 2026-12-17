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

class CompleteV2EnumFromValueTest implements RewriteTest {

    @Override
    public void defaults(RecipeSpec spec) {
        spec.recipeFromResources("org.openrewrite.aws.sdk.MigrateAwsSdkV1ToV2")
          .parser(JavaParser.fromJavaVersion()
            .classpathFromResources(new InMemoryExecutionContext(), "aws-java-sdk-core", "aws-java-sdk-dynamodb"));
    }

    @DocumentExample
    @Test
    void enumReadFromAGetterThatReturnedAString() {
        rewriteRun(
          //language=java
          java(
            """
              import com.amazonaws.services.dynamodbv2.AmazonDynamoDB;
              import com.amazonaws.services.dynamodbv2.model.DescribeTimeToLiveRequest;
              import com.amazonaws.services.dynamodbv2.model.TimeToLiveDescription;
              import com.amazonaws.services.dynamodbv2.model.TimeToLiveStatus;

              class Ttl {
                  TimeToLiveStatus status(AmazonDynamoDB dynamoDb, String table) {
                      TimeToLiveDescription description =
                              dynamoDb.describeTimeToLive(new DescribeTimeToLiveRequest().withTableName(table)).getTimeToLiveDescription();
                      return TimeToLiveStatus.fromValue(description.getTimeToLiveStatus());
                  }
              }
              """,
            """
              import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
              import software.amazon.awssdk.services.dynamodb.model.DescribeTimeToLiveRequest;
              import software.amazon.awssdk.services.dynamodb.model.TimeToLiveDescription;
              import software.amazon.awssdk.services.dynamodb.model.TimeToLiveStatus;

              class Ttl {
                  TimeToLiveStatus status(DynamoDbClient dynamoDb, String table) {
                      TimeToLiveDescription description =
                              dynamoDb.describeTimeToLive(DescribeTimeToLiveRequest.builder().tableName(table)
                                      .build()).timeToLiveDescription();
                      return description.timeToLiveStatus();
                  }
              }
              """
          )
        );
    }

    @Test
    void enumReadFromAString() {
        rewriteRun(
          //language=java
          java(
            """
              import com.amazonaws.services.dynamodbv2.model.TimeToLiveStatus;

              class Ttl {
                  TimeToLiveStatus status(String value) {
                      return TimeToLiveStatus.fromValue(value.trim());
                  }
              }
              """,
            """
              import software.amazon.awssdk.services.dynamodb.model.TimeToLiveStatus;

              class Ttl {
                  TimeToLiveStatus status(String value) {
                      return TimeToLiveStatus.fromValue(value.trim());
                  }
              }
              """
          )
        );
    }
}
