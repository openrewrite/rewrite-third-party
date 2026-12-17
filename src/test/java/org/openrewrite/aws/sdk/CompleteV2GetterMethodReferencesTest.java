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

class CompleteV2GetterMethodReferencesTest implements RewriteTest {

    @Override
    public void defaults(RecipeSpec spec) {
        spec.recipeFromResources("org.openrewrite.aws.sdk.MigrateAwsSdkV1ToV2")
          .parser(JavaParser.fromJavaVersion()
            .classpathFromResources(new InMemoryExecutionContext(), "aws-java-sdk-core", "aws-java-sdk-s3", "aws-java-sdk-dynamodb"));
    }

    @DocumentExample
    @Test
    void getterReferencesOnAListing() {
        rewriteRun(
          //language=java
          java(
            """
              import com.amazonaws.services.s3.AmazonS3;
              import com.amazonaws.services.s3.model.ListObjectsV2Request;
              import com.amazonaws.services.s3.model.S3ObjectSummary;

              import java.util.List;
              import java.util.stream.Collectors;

              class Keys {
                  List<String> keys(AmazonS3 s3, String bucket) {
                      return s3.listObjectsV2(new ListObjectsV2Request().withBucketName(bucket)).getObjectSummaries().stream()
                              .map(S3ObjectSummary::getKey)
                              .collect(Collectors.toList());
                  }
              }
              """,
            """
              import software.amazon.awssdk.services.s3.S3Client;
              import software.amazon.awssdk.services.s3.model.ListObjectsV2Request;
              import software.amazon.awssdk.services.s3.model.S3Object;

              import java.util.List;
              import java.util.stream.Collectors;

              class Keys {
                  List<String> keys(S3Client s3, String bucket) {
                      return s3.listObjectsV2(ListObjectsV2Request.builder().bucket(bucket)
                                      .build()).contents().stream()
                              .map(S3Object::key)
                              .collect(Collectors.toList());
                  }
              }
              """
          )
        );
    }

    @Test
    void getterReferencesOnAnAttributeValue() {
        rewriteRun(
          //language=java
          java(
            """
              import com.amazonaws.services.dynamodbv2.model.AttributeValue;

              import java.util.List;
              import java.util.stream.Collectors;

              class Values {
                  List<String> strings(List<AttributeValue> values) {
                      return values.stream().map(AttributeValue::getS).collect(Collectors.toList());
                  }
              }
              """,
            """
              import software.amazon.awssdk.services.dynamodb.model.AttributeValue;

              import java.util.List;
              import java.util.stream.Collectors;

              class Values {
                  List<String> strings(List<AttributeValue> values) {
                      return values.stream().map(AttributeValue::s).collect(Collectors.toList());
                  }
              }
              """
          )
        );
    }
}
