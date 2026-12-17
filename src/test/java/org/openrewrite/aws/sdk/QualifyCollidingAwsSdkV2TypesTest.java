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

/**
 * A project class named like the SDK v2 type that replaces an SDK v1 one, such as its own {@code S3Client} wrapping
 * {@code AmazonS3}.
 */
class QualifyCollidingAwsSdkV2TypesTest implements RewriteTest {

    @Override
    public void defaults(RecipeSpec spec) {
        spec.recipeFromResources("org.openrewrite.aws.sdk.MigrateAwsSdkV1ToV2")
          .parser(JavaParser.fromJavaVersion()
            .classpathFromResources(new InMemoryExecutionContext(), "aws-java-sdk-core", "aws-java-sdk-s3"));
    }

    @DocumentExample
    @Test
    void projectClassNamedLikeTheV2ClientWithModelOnDemand() {
        rewriteRun(
          //language=java
          java(
            """
              package com.acme.client;

              import com.amazonaws.services.s3.AmazonS3;
              import com.amazonaws.services.s3.model.*;

              import java.util.List;
              import java.util.stream.Collectors;

              public class S3Client {
                  private final AmazonS3 s3Client;

                  public S3Client(AmazonS3 s3Client) {
                      this.s3Client = s3Client;
                  }

                  public List<String> keys(String bucket, String prefix) throws AmazonS3Exception {
                      ListObjectsV2Request request = new ListObjectsV2Request()
                              .withBucketName(bucket)
                              .withPrefix(prefix);
                      ListObjectsV2Result result = s3Client.listObjectsV2(request);
                      return result.getObjectSummaries().stream()
                              .map(S3ObjectSummary::getKey)
                              .collect(Collectors.toList());
                  }

                  public void delete(String bucket, String key) {
                      s3Client.deleteObject(new DeleteObjectRequest(bucket, key));
                  }
              }
              """,
            """
              package com.acme.client;

              import software.amazon.awssdk.services.s3.model.*;

              import java.util.List;
              import java.util.stream.Collectors;

              public class S3Client {
                  private final software.amazon.awssdk.services.s3.S3Client s3Client;

                  public S3Client(software.amazon.awssdk.services.s3.S3Client s3Client) {
                      this.s3Client = s3Client;
                  }

                  public List<String> keys(String bucket, String prefix) throws S3Exception {
                      ListObjectsV2Request request = ListObjectsV2Request.builder()
                              .bucket(bucket)
                              .prefix(prefix)
                              .build();
                      ListObjectsV2Response result = s3Client.listObjectsV2(request);
                      return result.contents().stream()
                              .map(S3Object::key)
                              .collect(Collectors.toList());
                  }

                  public void delete(String bucket, String key) {
                      s3Client.deleteObject(DeleteObjectRequest.builder().bucket(bucket).key(key)
                              .build());
                  }
              }
              """
          )
        );
    }

    @Test
    void projectClassNamedLikeTheV2Client() {
        rewriteRun(
          //language=java
          java(
            """
              package com.acme.client;

              import com.amazonaws.services.s3.AmazonS3;

              public class S3Client {
                  private final AmazonS3 s3Client;

                  public S3Client(AmazonS3 s3Client) {
                      this.s3Client = s3Client;
                  }

                  public void delete(String bucket, String key) {
                      s3Client.deleteObject(bucket, key);
                  }
              }
              """,
            """
              package com.acme.client;

              import software.amazon.awssdk.services.s3.model.DeleteObjectRequest;

              public class S3Client {
                  private final software.amazon.awssdk.services.s3.S3Client s3Client;

                  public S3Client(software.amazon.awssdk.services.s3.S3Client s3Client) {
                      this.s3Client = s3Client;
                  }

                  public void delete(String bucket, String key) {
                      s3Client.deleteObject(DeleteObjectRequest.builder().bucket(bucket).key(key)
                              .build());
                  }
              }
              """
          )
        );
    }

    @Test
    void projectClassNamedLikeTheV2ClientInTheSamePackage() {
        rewriteRun(
          //language=java
          java(
            """
              package com.acme.client;

              public class S3Client {
                  public void close() {
                  }
              }
              """
          ),
          //language=java
          java(
            """
              package com.acme.client;

              import com.amazonaws.services.s3.AmazonS3;

              class Clients {
                  S3Client wrapper;
                  AmazonS3 amazonS3;

                  void close() {
                      wrapper.close();
                      amazonS3.shutdown();
                  }
              }
              """,
            """
              package com.acme.client;

              class Clients {
                  S3Client wrapper;
                  software.amazon.awssdk.services.s3.S3Client amazonS3;

                  void close() {
                      wrapper.close();
                      amazonS3.close();
                  }
              }
              """
          )
        );
    }

    @Test
    void projectClassNamedLikeTheV2ClientImported() {
        rewriteRun(
          //language=java
          java(
            """
              package com.acme.client;

              public class S3Client {
                  public S3Client(Object s3) {
                  }
              }
              """
          ),
          //language=java
          java(
            """
              package com.acme.config;

              import com.acme.client.S3Client;
              import com.amazonaws.services.s3.AmazonS3;
              import com.amazonaws.services.s3.AmazonS3ClientBuilder;

              class Config {
                  AmazonS3 amazonS3() {
                      return AmazonS3ClientBuilder.defaultClient();
                  }

                  S3Client s3Client(AmazonS3 amazonS3) {
                      return new S3Client(amazonS3);
                  }
              }
              """,
            """
              package com.acme.config;

              import com.acme.client.S3Client;

              class Config {
                  software.amazon.awssdk.services.s3.S3Client amazonS3() {
                      return software.amazon.awssdk.services.s3.S3Client.create();
                  }

                  S3Client s3Client(software.amazon.awssdk.services.s3.S3Client amazonS3) {
                      return new S3Client(amazonS3);
                  }
              }
              """
          )
        );
    }

    @Test
    void noCollisionKeepsTheImport() {
        rewriteRun(
          //language=java
          java(
            """
              package com.acme.client;

              import com.amazonaws.services.s3.AmazonS3;

              public class Storage {
                  private AmazonS3 s3;
              }
              """,
            """
              package com.acme.client;

              import software.amazon.awssdk.services.s3.S3Client;

              public class Storage {
                  private S3Client s3;
              }
              """
          )
        );
    }
}
