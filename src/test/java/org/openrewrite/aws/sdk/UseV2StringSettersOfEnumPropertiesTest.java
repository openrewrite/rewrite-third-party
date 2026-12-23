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
import org.openrewrite.kotlin.KotlinParser;
import org.openrewrite.test.RecipeSpec;
import org.openrewrite.test.RewriteTest;

import static org.openrewrite.java.Assertions.java;
import static org.openrewrite.kotlin.Assertions.kotlin;

class UseV2StringSettersOfEnumPropertiesTest implements RewriteTest {

    @Override
    public void defaults(RecipeSpec spec) {
        spec.recipe(new UseV2StringSettersOfEnumProperties())
               .parser(JavaParser.fromJavaVersion()
                      .classpathFromResources(new InMemoryExecutionContext(), "aws-java-sdk-core", "aws-java-sdk-sqs"));
    }

    @DocumentExample
    @Test
    void stringListOfEnumValues() {
        rewriteRun(
               //language=java
               java(
                      """
                             import com.amazonaws.services.sqs.model.GetQueueAttributesRequest;

                             import java.util.List;

                             class Queues {
                                 GetQueueAttributesRequest request(List<String> names) {
                                     return new GetQueueAttributesRequest().withAttributeNames(names).withQueueUrl("url");
                                 }
                             }
                             """,
                      """
                             import com.amazonaws.services.sqs.model.GetQueueAttributesRequest;

                             import java.util.List;

                             class Queues {
                                 GetQueueAttributesRequest request(List<String> names) {
                                     return new GetQueueAttributesRequest().withAttributeNamesWithStrings(names).withQueueUrl("url");
                                 }
                             }
                             """
               )
        );
    }

    @Test
    void kotlinIsLeftToTheKotlinMigration() {
        rewriteRun(
               spec -> spec.parser(KotlinParser.builder()
                      .classpathFromResources(new InMemoryExecutionContext(), "aws-java-sdk-core", "aws-java-sdk-sqs")),
               kotlin(
                      """
                             import com.amazonaws.services.sqs.model.GetQueueAttributesRequest

                             fun request(names: List<String>) = GetQueueAttributesRequest().withAttributeNames(names)
                             """
               )
        );
    }
}
