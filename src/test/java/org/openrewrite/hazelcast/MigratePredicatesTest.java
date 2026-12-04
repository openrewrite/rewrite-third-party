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

import org.junit.jupiter.api.Test;
import org.openrewrite.DocumentExample;
import org.openrewrite.InMemoryExecutionContext;
import org.openrewrite.java.JavaParser;
import org.openrewrite.test.RecipeSpec;
import org.openrewrite.test.RewriteTest;
import org.openrewrite.test.TypeValidation;

import static org.openrewrite.java.Assertions.java;

class MigratePredicatesTest implements RewriteTest {

    @Override
    public void defaults(RecipeSpec spec) {
        spec.recipe(new MigratePredicates())
          .parser(JavaParser.fromJavaVersion()
            .classpathFromResources(new InMemoryExecutionContext(), "hazelcast-3"))
          .afterTypeValidationOptions(TypeValidation.none());
    }

    @DocumentExample
    @Test
    void factories() {
        rewriteRun(
          //language=java
          java(
            """
              import com.hazelcast.query.EntryObject;
              import com.hazelcast.query.PagingPredicate;
              import com.hazelcast.query.Predicate;
              import com.hazelcast.query.PredicateBuilder;
              import com.hazelcast.query.SqlPredicate;
              import com.hazelcast.query.TruePredicate;

              class Queries {
                  void build() {
                      EntryObject eo = new PredicateBuilder().getEntryObject();
                      Predicate active = eo.get("active").equal(true);
                      PagingPredicate page = new PagingPredicate(active, 10);
                      Predicate sql = new SqlPredicate("age > 30");
                      Predicate all = TruePredicate.INSTANCE;
                  }
              }
              """,
            """
              import com.hazelcast.query.*;

              class Queries {
                  void build() {
                      EntryObject eo = Predicates.newPredicateBuilder().getEntryObject();
                      Predicate active = eo.get("active").equal(true);
                      PagingPredicate page = Predicates.pagingPredicate(active, 10);
                      Predicate sql = Predicates.sql("age > 30");
                      Predicate all = Predicates.alwaysTrue();
                  }
              }
              """
          )
        );
    }
}
