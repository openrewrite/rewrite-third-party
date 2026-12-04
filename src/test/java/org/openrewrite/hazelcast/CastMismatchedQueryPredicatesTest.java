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
package org.openrewrite.hazelcast;

import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.openrewrite.DocumentExample;
import org.openrewrite.InMemoryExecutionContext;
import org.openrewrite.java.JavaParser;
import org.openrewrite.test.RecipeSpec;
import org.openrewrite.test.RewriteTest;

import static org.openrewrite.java.Assertions.java;

class CastMismatchedQueryPredicatesTest implements RewriteTest {

    @Override
    public void defaults(RecipeSpec spec) {
        spec.recipe(new CastMismatchedQueryPredicates())
          .parser(JavaParser.fromJavaVersion()
            .classpathFromResources(new InMemoryExecutionContext(), "hazelcast-3"));
    }

    @DocumentExample
    @Test
    void predicateTypedOtherThanTheMap() {
        rewriteRun(
          //language=java
          java(
            """
              import com.hazelcast.core.IMap;
              import com.hazelcast.query.EntryObject;
              import com.hazelcast.query.Predicate;
              import com.hazelcast.query.PredicateBuilder;

              import java.util.Collection;
              import java.util.Set;

              class Tokens {
                  @SuppressWarnings("unchecked")
                  Collection<Token> byUser(IMap<String, Token> tokens, String userId) {
                      EntryObject eo = new PredicateBuilder().getEntryObject();
                      Predicate<String, String> predicate = eo.get("userId").equal(userId);
                      Set<String> keys = tokens.keySet(predicate);
                      return tokens.values(predicate);
                  }

                  static class Token {
                  }
              }
              """,
            """
              import com.hazelcast.core.IMap;
              import com.hazelcast.query.EntryObject;
              import com.hazelcast.query.Predicate;
              import com.hazelcast.query.PredicateBuilder;

              import java.util.Collection;
              import java.util.Set;

              class Tokens {
                  @SuppressWarnings("unchecked")
                  Collection<Token> byUser(IMap<String, Token> tokens, String userId) {
                      EntryObject eo = new PredicateBuilder().getEntryObject();
                      Predicate<String, String> predicate = eo.get("userId").equal(userId);
                      Set<String> keys = tokens.keySet((Predicate<String, Tokens.Token>) (Predicate) predicate);
                      return tokens.values((Predicate<String, Tokens.Token>) (Predicate) predicate);
                  }

                  static class Token {
                  }
              }
              """
          )
        );
    }

    @Test
    void predicateClassForOtherKeys() {
        rewriteRun(
          //language=java
          java(
            """
              import com.hazelcast.core.IMap;
              import com.hazelcast.query.Predicate;

              import java.util.List;
              import java.util.Map;
              import java.util.stream.Collectors;

              class Triggers {
                  IMap<String, Trigger> triggersByKey;

                  List<Long> forJob(Long job) {
                      return triggersByKey.values(new ByJob(job)).stream()
                              .map(trigger -> trigger.job)
                              .collect(Collectors.toList());
                  }

                  static class Trigger {
                      Long job;
                  }

                  static class ByJob implements Predicate<Long, Trigger> {
                      private final Long job;

                      ByJob(Long job) {
                          this.job = job;
                      }

                      @Override
                      public boolean apply(Map.Entry<Long, Trigger> entry) {
                          return job.equals(entry.getValue().job);
                      }
                  }
              }
              """,
            """
              import com.hazelcast.core.IMap;
              import com.hazelcast.query.Predicate;

              import java.util.List;
              import java.util.Map;
              import java.util.stream.Collectors;

              class Triggers {
                  IMap<String, Trigger> triggersByKey;

                  List<Long> forJob(Long job) {
                      return triggersByKey.values((Predicate<String, Triggers.Trigger>) (Predicate) new ByJob(job)).stream()
                              .map(trigger -> trigger.job)
                              .collect(Collectors.toList());
                  }

                  static class Trigger {
                      Long job;
                  }

                  static class ByJob implements Predicate<Long, Trigger> {
                      private final Long job;

                      ByJob(Long job) {
                          this.job = job;
                      }

                      @Override
                      public boolean apply(Map.Entry<Long, Trigger> entry) {
                          return job.equals(entry.getValue().job);
                      }
                  }
              }
              """
          )
        );
    }

    @Test
    void qualifiedWhereAnotherPredicateIsImported() {
        rewriteRun(
          //language=java
          java(
            """
              import com.hazelcast.core.IMap;

              import java.util.Collection;
              import java.util.function.Predicate;

              class Names {
                  Predicate<String> filter;

                  Collection<String> active(IMap<Long, String> names, com.hazelcast.query.Predicate<String, String> predicate) {
                      return names.values(predicate);
                  }
              }
              """,
            """
              import com.hazelcast.core.IMap;

              import java.util.Collection;
              import java.util.function.Predicate;

              class Names {
                  Predicate<String> filter;

                  Collection<String> active(IMap<Long, String> names, com.hazelcast.query.Predicate<String, String> predicate) {
                      return names.values((com.hazelcast.query.Predicate<Long, String>) (com.hazelcast.query.Predicate) predicate);
                  }
              }
              """
          )
        );
    }

    @Nested
    class NoChange {
        @Test
        void predicateTypedAfterTheMap() {
            rewriteRun(
              //language=java
              java(
                """
                  import com.hazelcast.core.IMap;
                  import com.hazelcast.query.Predicate;
                  import com.hazelcast.query.Predicates;

                  import java.util.Collection;

                  class Names {
                      @SuppressWarnings("unchecked")
                      Collection<String> active(IMap<Long, String> names, Predicate<Long, String> predicate) {
                          names.values(Predicates.equal("active", true));
                          return names.values(predicate);
                      }
                  }
                  """
              )
            );
        }
    }
}
