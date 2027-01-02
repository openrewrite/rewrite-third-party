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
package io.quarkus.updates.core.quarkus35;

import org.junit.jupiter.api.Test;
import org.openrewrite.DocumentExample;
import org.openrewrite.InMemoryExecutionContext;
import org.openrewrite.java.JavaParser;
import org.openrewrite.test.RecipeSpec;
import org.openrewrite.test.RewriteTest;

import static org.openrewrite.java.Assertions.java;

class MutinyUniMemoizeAtLeastTest implements RewriteTest {

    @Override
    public void defaults(RecipeSpec spec) {
        spec.recipeFromResources("io.quarkus.updates.core.quarkus35.MutinyUniMemoizeAtLeast")
          .parser(JavaParser.fromJavaVersion().classpathFromResources(new InMemoryExecutionContext(), "mutiny"))
          // Quarkus's recipe has no description, which this check asks for
          .validateRecipeSerialization(false);
    }

    @DocumentExample
    @Test
    void atLeastToForFixedDuration() {
        rewriteRun(
          //language=java
          java(
            """
              import io.smallrye.mutiny.Uni;

              import java.time.Duration;

              class Test {
                  Uni<String> cache(Uni<String> uni, Duration duration) {
                      return uni.memoize().atLeast(duration);
                  }
              }
              """,
            """
              import io.smallrye.mutiny.Uni;

              import java.time.Duration;

              class Test {
                  Uni<String> cache(Uni<String> uni, Duration duration) {
                      return uni.memoize().forFixedDuration(duration);
                  }
              }
              """
          )
        );
    }
}
