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
import org.openrewrite.test.RecipeQualityValidation;
import org.openrewrite.test.RecipeSpec;
import org.openrewrite.test.RewriteTest;
import org.openrewrite.test.TypeValidation;

import static org.openrewrite.java.Assertions.java;

/**
 * S3 v1 model types that v2-migration leaves behind or replaces without importing the replacement:
 * {@code S3Object}, {@code S3ObjectInputStream} and the streaming {@code PutObjectRequest} constructors.
 */
class MigrateS3StreamingObjectsTest implements RewriteTest {

    @Override
    public void defaults(RecipeSpec spec) {
        spec.recipeFromResources("org.openrewrite.aws.sdk.MigrateAwsSdkV1ToV2")
          .parser(JavaParser.fromJavaVersion()
            .classpathFromResources(new InMemoryExecutionContext(), "aws-java-sdk-core", "aws-java-sdk-s3"));
    }

    @DocumentExample
    @Test
    void uploadOfAStreamWithItsMetadataKeepsItsContent() {
        rewriteRun(
          // v2-migration's putObject templates leave RequestBody and the request builder without types
          spec -> spec.recipeQualityValidation(RecipeQualityValidation.builder().types(TypeValidation.none()).build()),
          //language=java
          java(
            """
              import com.amazonaws.services.s3.AmazonS3;
              import com.amazonaws.services.s3.model.ObjectMetadata;
              import com.amazonaws.services.s3.model.PutObjectRequest;

              import java.io.ByteArrayInputStream;

              class Uploads {
                  AmazonS3 s3Client;

                  void put(String bucket, String key, byte[] bytes) {
                      ObjectMetadata objectMetadata = new ObjectMetadata();
                      objectMetadata.setContentLength(bytes.length);
                      s3Client.putObject(new PutObjectRequest(bucket,
                              key,
                              new ByteArrayInputStream(bytes),
                              objectMetadata));
                  }

                  void putDeclared(String bucket, String key, byte[] bytes) {
                      ObjectMetadata objectMetadata = new ObjectMetadata();
                      objectMetadata.setContentLength(bytes.length);

                      PutObjectRequest putObjectRequest = new PutObjectRequest(bucket, key, new ByteArrayInputStream(bytes), objectMetadata);

                      s3Client.putObject(putObjectRequest);
                  }
              }
              """,
            """
              import software.amazon.awssdk.core.sync.RequestBody;
              import software.amazon.awssdk.services.s3.S3Client;
              import software.amazon.awssdk.services.s3.model.HeadObjectResponse;
              import software.amazon.awssdk.services.s3.model.PutObjectRequest;

              import java.io.ByteArrayInputStream;

              class Uploads {
                  S3Client s3Client;

                  void put(String bucket, String key, byte[] bytes) {
                      HeadObjectResponse objectMetadata = HeadObjectResponse.builder()
                              .build();
                      s3Client.putObject(PutObjectRequest.builder().bucket(bucket).key(key).contentLength((long) bytes.length)
                              .build(), RequestBody.fromInputStream(new ByteArrayInputStream(bytes), bytes.length));
                  }

                  void putDeclared(String bucket, String key, byte[] bytes) {
                      HeadObjectResponse objectMetadata = HeadObjectResponse.builder()
                              .build();

                      s3Client.putObject(PutObjectRequest.builder().bucket(bucket).key(key).contentLength((long) bytes.length)
                              .build(), RequestBody.fromInputStream(new ByteArrayInputStream(bytes), bytes.length));
                  }
              }
              """
          )
        );
    }

    @Test
    void uploadWithTheModelImportedOnDemand() {
        rewriteRun(
          // v2-migration's putObject templates leave RequestBody and the request builder without types
          spec -> spec.recipeQualityValidation(RecipeQualityValidation.builder().types(TypeValidation.none()).build()),
          //language=java
          java(
            """
              import com.amazonaws.services.s3.AmazonS3;
              import com.amazonaws.services.s3.model.*;

              import java.io.ByteArrayInputStream;

              class Uploads {
                  AmazonS3 s3Client;

                  void put(String bucket, String key, byte[] bytes) {
                      ObjectMetadata objectMetadata = new ObjectMetadata();
                      objectMetadata.setContentLength(bytes.length);
                      PutObjectRequest putObjectRequest = new PutObjectRequest(bucket, key, new ByteArrayInputStream(bytes), objectMetadata);
                      s3Client.putObject(putObjectRequest);
                  }
              }
              """,
            """
              import software.amazon.awssdk.core.sync.RequestBody;
              import software.amazon.awssdk.services.s3.S3Client;
              import software.amazon.awssdk.services.s3.model.*;

              import java.io.ByteArrayInputStream;

              class Uploads {
                  S3Client s3Client;

                  void put(String bucket, String key, byte[] bytes) {
                      HeadObjectResponse objectMetadata = HeadObjectResponse.builder()
                              .build();
                      s3Client.putObject(PutObjectRequest.builder().bucket(bucket).key(key).contentLength((long) bytes.length)
                              .build(), RequestBody.fromInputStream(new ByteArrayInputStream(bytes), bytes.length));
                  }
              }
              """
          )
        );
    }

    @Test
    void requestUsedTwiceIsLeftToV2Migration() {
        rewriteRun(
          spec -> spec.recipe(new PrepareS3StreamingRequests()),
          //language=java
          java(
            """
              import com.amazonaws.services.s3.AmazonS3;
              import com.amazonaws.services.s3.model.ObjectMetadata;
              import com.amazonaws.services.s3.model.PutObjectRequest;

              import java.io.InputStream;

              class Uploads {
                  void put(AmazonS3 s3Client, String bucket, String key, InputStream in, ObjectMetadata metadata) {
                      PutObjectRequest request = new PutObjectRequest(bucket, key, in, metadata);
                      s3Client.putObject(request);
                      System.out.println(request.getKey());
                  }
              }
              """
          )
        );
    }

    @Test
    void objectContentIsImportedAndItsStreamIsAnInputStream() {
        rewriteRun(
          //language=java
          java(
            """
              import com.amazonaws.services.s3.AmazonS3;
              import com.amazonaws.services.s3.model.S3Object;
              import com.amazonaws.services.s3.model.S3ObjectInputStream;

              import java.io.InputStream;
              import java.util.zip.GZIPInputStream;

              class Downloads {
                  AmazonS3 s3Client;

                  InputStream unzipped(String bucket, String key) throws Exception {
                      S3Object object = s3Client.getObject(bucket, key);
                      return new GZIPInputStream(object.getObjectContent());
                  }

                  int firstByte(String bucket, String key) throws Exception {
                      S3Object object = s3Client.getObject(bucket, key);
                      S3ObjectInputStream inputStream = object.getObjectContent();
                      return inputStream.read();
                  }
              }
              """,
            """
              import software.amazon.awssdk.core.ResponseInputStream;
              import software.amazon.awssdk.services.s3.S3Client;
              import software.amazon.awssdk.services.s3.model.GetObjectRequest;
              import software.amazon.awssdk.services.s3.model.GetObjectResponse;

              import java.io.InputStream;
              import java.util.zip.GZIPInputStream;

              class Downloads {
                  S3Client s3Client;

                  InputStream unzipped(String bucket, String key) throws Exception {
                      ResponseInputStream<GetObjectResponse> object = s3Client.getObject(GetObjectRequest.builder().bucket(bucket).key(key)
                              .build());
                      return new GZIPInputStream(object);
                  }

                  int firstByte(String bucket, String key) throws Exception {
                      ResponseInputStream<GetObjectResponse> object = s3Client.getObject(GetObjectRequest.builder().bucket(bucket).key(key)
                              .build());
                      InputStream inputStream = object;
                      return inputStream.read();
                  }
              }
              """
          )
        );
    }
}
