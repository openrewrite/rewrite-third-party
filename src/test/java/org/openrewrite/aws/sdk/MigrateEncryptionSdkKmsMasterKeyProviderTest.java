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

import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.openrewrite.DocumentExample;
import org.openrewrite.InMemoryExecutionContext;
import org.openrewrite.java.JavaParser;
import org.openrewrite.test.RecipeSpec;
import org.openrewrite.test.RewriteTest;

import static org.openrewrite.java.Assertions.java;

class MigrateEncryptionSdkKmsMasterKeyProviderTest implements RewriteTest {

    @Override
    public void defaults(RecipeSpec spec) {
        spec.recipe(new MigrateEncryptionSdkKmsMasterKeyProvider())
               .parser(JavaParser.fromJavaVersion()
                      .classpathFromResources(new InMemoryExecutionContext(),
                             "aws-java-sdk-core",
                             "aws-java-sdk-kms",
                             "aws-encryption-sdk-java",
                             "aws-core-2",
                             "kms-2",
                             "regions-2",
                             "sdk-core-2",
                             "utils-2"));
    }

    @DocumentExample
    @Test
    void credentialsProviderAndRegion() {
        rewriteRun(
               //language=java
               java(
                      """
                             import com.amazonaws.auth.AWSCredentialsProvider;
                             import com.amazonaws.encryptionsdk.kms.KmsMasterKeyProvider;

                             class Encryption {
                                 KmsMasterKeyProvider keyProvider(AWSCredentialsProvider credentials, String keyArn) {
                                     return KmsMasterKeyProvider.builder()
                                             .withCredentials(credentials)
                                             .withDefaultRegion("us-east-1")
                                             .buildStrict(keyArn);
                                 }
                             }
                             """,
                      """
                             import com.amazonaws.auth.AWSCredentialsProvider;
                             import com.amazonaws.encryptionsdk.kmssdkv2.KmsMasterKeyProvider;
                             import software.amazon.awssdk.regions.Region;
                             import software.amazon.awssdk.services.kms.KmsClient;

                             class Encryption {
                                 KmsMasterKeyProvider keyProvider(AWSCredentialsProvider credentials, String keyArn) {
                                     return KmsMasterKeyProvider.builder()
                                             .builderSupplier(() -> KmsClient.builder().credentialsProvider(credentials))
                                             .defaultRegion(Region.of("us-east-1"))
                                             .buildStrict(keyArn);
                                 }
                             }
                             """
               )
        );
    }

    @Test
    void staticCredentials() {
        rewriteRun(
               //language=java
               java(
                      """
                             import com.amazonaws.auth.BasicAWSCredentials;
                             import com.amazonaws.encryptionsdk.kms.KmsMasterKeyProvider;

                             class Encryption {
                                 KmsMasterKeyProvider keyProvider(String keyArn) {
                                     return KmsMasterKeyProvider.builder().withCredentials(new BasicAWSCredentials("a", "b")).buildDiscovery();
                                 }
                             }
                             """,
                      """
                             import com.amazonaws.auth.BasicAWSCredentials;
                             import com.amazonaws.encryptionsdk.kmssdkv2.KmsMasterKeyProvider;
                             import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
                             import software.amazon.awssdk.services.kms.KmsClient;

                             class Encryption {
                                 KmsMasterKeyProvider keyProvider(String keyArn) {
                                     return KmsMasterKeyProvider.builder().builderSupplier(() -> KmsClient.builder().credentialsProvider(StaticCredentialsProvider.create(new BasicAWSCredentials("a", "b")))).buildDiscovery();
                                 }
                             }
                             """
               )
        );
    }

    @Test
    void clientBuilderIsMarked() {
        rewriteRun(
               //language=java
               java(
                      """
                             import com.amazonaws.encryptionsdk.kms.KmsMasterKeyProvider;
                             import com.amazonaws.services.kms.AWSKMSClientBuilder;

                             class Encryption {
                                 KmsMasterKeyProvider keyProvider(AWSKMSClientBuilder kms, String keyArn) {
                                     return KmsMasterKeyProvider.builder().withClientBuilder(kms).buildStrict(keyArn);
                                 }
                             }
                             """,
                      """
                             import com.amazonaws.encryptionsdk.kmssdkv2.KmsMasterKeyProvider;
                             import com.amazonaws.services.kms.AWSKMSClientBuilder;

                             class Encryption {
                                 KmsMasterKeyProvider keyProvider(AWSKMSClientBuilder kms, String keyArn) {
                                     return /*~~(This supplies AWS SDK v1 clients, which the Encryption SDK's `KmsMasterKeyProvider` for v2 can't use. Give it a `builderSupplier` that returns a v2 `KmsClientBuilder`, or a `customRegionalClientSupplier` that returns a v2 `KmsClient` for each `Region`.)~~>*/KmsMasterKeyProvider.builder().withClientBuilder(kms).buildStrict(keyArn);
                                 }
                             }
                             """
               )
        );
    }

    @Test
    void regionalClientSupplierImplementationIsMarked() {
        rewriteRun(
               //language=java
               java(
                      """
                             import com.amazonaws.encryptionsdk.kms.KmsMasterKeyProvider;
                             import com.amazonaws.services.kms.AWSKMS;

                             class Clients implements KmsMasterKeyProvider.RegionalClientSupplier {
                                 public AWSKMS getClient(String region) {
                                     return null;
                                 }
                             }
                             """,
                      """
                             import com.amazonaws.encryptionsdk.kmssdkv2.RegionalClientSupplier;
                             import com.amazonaws.services.kms.AWSKMS;

                             /*~~(This supplies AWS SDK v1 clients, which the Encryption SDK's `KmsMasterKeyProvider` for v2 can't use. Give it a `builderSupplier` that returns a v2 `KmsClientBuilder`, or a `customRegionalClientSupplier` that returns a v2 `KmsClient` for each `Region`.)~~>*/class Clients implements RegionalClientSupplier {
                                 public AWSKMS getClient(String region) {
                                     return null;
                                 }
                             }
                             """
               )
        );
    }

    @Test
    void mrkAwareProvider() {
        rewriteRun(
               //language=java
               java(
                      """
                             import com.amazonaws.auth.AWSCredentialsProvider;
                             import com.amazonaws.encryptionsdk.kms.AwsKmsMrkAwareMasterKeyProvider;

                             class Encryption {
                                 AwsKmsMrkAwareMasterKeyProvider keyProvider(AWSCredentialsProvider credentials) {
                                     return AwsKmsMrkAwareMasterKeyProvider.builder()
                                             .withCredentials(credentials)
                                             .withDiscoveryMrkRegion("us-east-1")
                                             .buildDiscovery();
                                 }
                             }
                             """,
                      """
                             import com.amazonaws.auth.AWSCredentialsProvider;
                             import com.amazonaws.encryptionsdk.kmssdkv2.AwsKmsMrkAwareMasterKeyProvider;
                             import software.amazon.awssdk.regions.Region;
                             import software.amazon.awssdk.services.kms.KmsClient;

                             class Encryption {
                                 AwsKmsMrkAwareMasterKeyProvider keyProvider(AWSCredentialsProvider credentials) {
                                     return AwsKmsMrkAwareMasterKeyProvider.builder()
                                             .builderSupplier(() -> KmsClient.builder().credentialsProvider(credentials))
                                             .discoveryMrkRegion(Region.of("us-east-1"))
                                             .buildDiscovery();
                                 }
                             }
                             """
               )
        );
    }

    @Test
    void reassignedCredentialsAreMarked() {
        rewriteRun(
               //language=java
               java(
                      """
                             import com.amazonaws.auth.AWSCredentialsProvider;
                             import com.amazonaws.encryptionsdk.kms.KmsMasterKeyProvider;

                             class Encryption {
                                 KmsMasterKeyProvider keyProvider(AWSCredentialsProvider credentials, AWSCredentialsProvider fallback, String keyArn) {
                                     if (credentials == null) {
                                         credentials = fallback;
                                     }
                                     return KmsMasterKeyProvider.builder().withCredentials(credentials).buildStrict(keyArn);
                                 }
                             }
                             """,
                      """
                             import com.amazonaws.auth.AWSCredentialsProvider;
                             import com.amazonaws.encryptionsdk.kmssdkv2.KmsMasterKeyProvider;

                             class Encryption {
                                 KmsMasterKeyProvider keyProvider(AWSCredentialsProvider credentials, AWSCredentialsProvider fallback, String keyArn) {
                                     if (credentials == null) {
                                         credentials = fallback;
                                     }
                                     return /*~~(The v2 provider reads these credentials inside a `builderSupplier` lambda, which can't use a variable that is reassigned. Assign them to an effectively final variable first.)~~>*/KmsMasterKeyProvider.builder().withCredentials(credentials).buildStrict(keyArn);
                                 }
                             }
                             """
               )
        );
    }

    @Test
    void regionalClientSupplierLambdaIsMarked() {
        rewriteRun(
               //language=java
               java(
                      """
                             import com.amazonaws.encryptionsdk.kms.KmsMasterKeyProvider;
                             import com.amazonaws.services.kms.AWSKMSClientBuilder;

                             class Clients {
                                 KmsMasterKeyProvider.RegionalClientSupplier supplier() {
                                     return region -> AWSKMSClientBuilder.standard().withRegion(region).build();
                                 }
                             }
                             """,
                      """
                             import com.amazonaws.encryptionsdk.kmssdkv2.RegionalClientSupplier;
                             import com.amazonaws.services.kms.AWSKMSClientBuilder;

                             class Clients {
                                 RegionalClientSupplier supplier() {
                                     return /*~~(This supplies AWS SDK v1 clients, which the Encryption SDK's `KmsMasterKeyProvider` for v2 can't use. Give it a `builderSupplier` that returns a v2 `KmsClientBuilder`, or a `customRegionalClientSupplier` that returns a v2 `KmsClient` for each `Region`.)~~>*/region -> AWSKMSClientBuilder.standard().withRegion(region).build();
                                 }
                             }
                             """
               )
        );
    }

    @Nested
    class NoChange {

        @Test
        void alreadyOnKmsSdkV2() {
            rewriteRun(
                   //language=java
                   java(
                          """
                                 import com.amazonaws.encryptionsdk.kmssdkv2.KmsMasterKeyProvider;
                                 import software.amazon.awssdk.regions.Region;

                                 class Encryption {
                                     KmsMasterKeyProvider keyProvider(String keyArn) {
                                         return KmsMasterKeyProvider.builder().defaultRegion(Region.of("us-east-1")).buildStrict(keyArn);
                                     }
                                 }
                                 """
                   )
            );
        }
    }
}
