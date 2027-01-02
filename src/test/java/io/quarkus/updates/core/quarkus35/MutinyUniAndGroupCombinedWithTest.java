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

class MutinyUniAndGroupCombinedWithTest implements RewriteTest {

    @Override
    public void defaults(RecipeSpec spec) {
        spec.recipeFromResources("io.quarkus.updates.core.quarkus35.MutinyUniAndGroupCombinedWith")
          .parser(JavaParser.fromJavaVersion().classpathFromResources(new InMemoryExecutionContext(), "mutiny"))
          // Quarkus's recipe has no description, which this check asks for
          .validateRecipeSerialization(false);
    }

    @DocumentExample
    @Test
    void combinedWithToWith() {
        rewriteRun(
          //language=java
          java(
            """
              import io.smallrye.mutiny.Uni;
              import io.smallrye.mutiny.groups.UniAndGroup2;
              import io.smallrye.mutiny.groups.UniAndGroup3;
              import io.smallrye.mutiny.groups.UniAndGroup4;
              import io.smallrye.mutiny.groups.UniAndGroup5;
              import io.smallrye.mutiny.groups.UniAndGroup6;
              import io.smallrye.mutiny.groups.UniAndGroup7;
              import io.smallrye.mutiny.groups.UniAndGroup8;
              import io.smallrye.mutiny.groups.UniAndGroup9;
              import io.smallrye.mutiny.groups.UniAndGroupIterable;
              import io.smallrye.mutiny.tuples.Functions.Function3;
              import io.smallrye.mutiny.tuples.Functions.Function4;
              import io.smallrye.mutiny.tuples.Functions.Function5;
              import io.smallrye.mutiny.tuples.Functions.Function6;
              import io.smallrye.mutiny.tuples.Functions.Function7;
              import io.smallrye.mutiny.tuples.Functions.Function8;
              import io.smallrye.mutiny.tuples.Functions.Function9;

              import java.util.List;
              import java.util.function.BiFunction;
              import java.util.function.Function;

              class Test {
                  Uni<String> two(UniAndGroup2<Integer, Integer> unis, BiFunction<Integer, Integer, String> combinator) {
                      return unis.combinedWith(combinator);
                  }

                  Uni<String> three(UniAndGroup3<Integer, Integer, Integer> unis, Function3<Integer, Integer, Integer, String> combinator) {
                      return unis.combinedWith(combinator);
                  }

                  <T> Uni<T> four(UniAndGroup4<T, T, T, T> unis, Function4<T, T, T, T, T> combinator) {
                      return unis.combinedWith(combinator);
                  }

                  <T> Uni<T> five(UniAndGroup5<T, T, T, T, T> unis, Function5<T, T, T, T, T, T> combinator) {
                      return unis.combinedWith(combinator);
                  }

                  <T> Uni<T> six(UniAndGroup6<T, T, T, T, T, T> unis, Function6<T, T, T, T, T, T, T> combinator) {
                      return unis.combinedWith(combinator);
                  }

                  <T> Uni<T> seven(UniAndGroup7<T, T, T, T, T, T, T> unis, Function7<T, T, T, T, T, T, T, T> combinator) {
                      return unis.combinedWith(combinator);
                  }

                  <T> Uni<T> eight(UniAndGroup8<T, T, T, T, T, T, T, T> unis, Function8<T, T, T, T, T, T, T, T, T> combinator) {
                      return unis.combinedWith(combinator);
                  }

                  <T> Uni<T> nine(UniAndGroup9<T, T, T, T, T, T, T, T, T> unis, Function9<T, T, T, T, T, T, T, T, T, T> combinator) {
                      return unis.combinedWith(combinator);
                  }

                  Uni<String> many(UniAndGroupIterable<String> unis, Function<List<?>, String> combinator) {
                      return unis.combinedWith(combinator);
                  }

                  Uni<String> manyOfOneType(UniAndGroupIterable<String> unis, Function<List<String>, String> combinator) {
                      return unis.combinedWith(String.class, combinator);
                  }
              }
              """,
            """
              import io.smallrye.mutiny.Uni;
              import io.smallrye.mutiny.groups.UniAndGroup2;
              import io.smallrye.mutiny.groups.UniAndGroup3;
              import io.smallrye.mutiny.groups.UniAndGroup4;
              import io.smallrye.mutiny.groups.UniAndGroup5;
              import io.smallrye.mutiny.groups.UniAndGroup6;
              import io.smallrye.mutiny.groups.UniAndGroup7;
              import io.smallrye.mutiny.groups.UniAndGroup8;
              import io.smallrye.mutiny.groups.UniAndGroup9;
              import io.smallrye.mutiny.groups.UniAndGroupIterable;
              import io.smallrye.mutiny.tuples.Functions.Function3;
              import io.smallrye.mutiny.tuples.Functions.Function4;
              import io.smallrye.mutiny.tuples.Functions.Function5;
              import io.smallrye.mutiny.tuples.Functions.Function6;
              import io.smallrye.mutiny.tuples.Functions.Function7;
              import io.smallrye.mutiny.tuples.Functions.Function8;
              import io.smallrye.mutiny.tuples.Functions.Function9;

              import java.util.List;
              import java.util.function.BiFunction;
              import java.util.function.Function;

              class Test {
                  Uni<String> two(UniAndGroup2<Integer, Integer> unis, BiFunction<Integer, Integer, String> combinator) {
                      return unis.with(combinator);
                  }

                  Uni<String> three(UniAndGroup3<Integer, Integer, Integer> unis, Function3<Integer, Integer, Integer, String> combinator) {
                      return unis.with(combinator);
                  }

                  <T> Uni<T> four(UniAndGroup4<T, T, T, T> unis, Function4<T, T, T, T, T> combinator) {
                      return unis.with(combinator);
                  }

                  <T> Uni<T> five(UniAndGroup5<T, T, T, T, T> unis, Function5<T, T, T, T, T, T> combinator) {
                      return unis.with(combinator);
                  }

                  <T> Uni<T> six(UniAndGroup6<T, T, T, T, T, T> unis, Function6<T, T, T, T, T, T, T> combinator) {
                      return unis.with(combinator);
                  }

                  <T> Uni<T> seven(UniAndGroup7<T, T, T, T, T, T, T> unis, Function7<T, T, T, T, T, T, T, T> combinator) {
                      return unis.with(combinator);
                  }

                  <T> Uni<T> eight(UniAndGroup8<T, T, T, T, T, T, T, T> unis, Function8<T, T, T, T, T, T, T, T, T> combinator) {
                      return unis.with(combinator);
                  }

                  <T> Uni<T> nine(UniAndGroup9<T, T, T, T, T, T, T, T, T> unis, Function9<T, T, T, T, T, T, T, T, T, T> combinator) {
                      return unis.with(combinator);
                  }

                  Uni<String> many(UniAndGroupIterable<String> unis, Function<List<?>, String> combinator) {
                      return unis.with(combinator);
                  }

                  Uni<String> manyOfOneType(UniAndGroupIterable<String> unis, Function<List<String>, String> combinator) {
                      return unis.with(String.class, combinator);
                  }
              }
              """
          )
        );
    }
}
