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

class MigrateICompletableFutureTest implements RewriteTest {

    @Override
    public void defaults(RecipeSpec spec) {
        spec.recipe(new MigrateICompletableFuture())
          .parser(JavaParser.fromJavaVersion()
            .classpathFromResources(new InMemoryExecutionContext(), "hazelcast-3"))
          .afterTypeValidationOptions(TypeValidation.none());
    }

    @DocumentExample
    @Test
    void futureMethods() {
        rewriteRun(
          //language=java
          java(
            """
              import com.hazelcast.core.ICompletableFuture;
              import com.hazelcast.ringbuffer.ReadResultSet;
              import com.hazelcast.ringbuffer.Ringbuffer;

              import java.util.concurrent.TimeUnit;

              class Reader {
                  ReadResultSet<String> read(Ringbuffer<String> ring) throws Exception {
                      ICompletableFuture<ReadResultSet<String>> future = ring.readManyAsync(0, 1, 10, null);
                      if (future.isDone()) {
                          return future.get();
                      }
                      return future.get(1, TimeUnit.SECONDS);
                  }
              }
              """,
            """
              import com.hazelcast.core.ICompletableFuture;
              import com.hazelcast.ringbuffer.ReadResultSet;
              import com.hazelcast.ringbuffer.Ringbuffer;

              import java.util.concurrent.TimeUnit;

              class Reader {
                  ReadResultSet<String> read(Ringbuffer<String> ring) throws Exception {
                      ICompletableFuture<ReadResultSet<String>> future = ring.readManyAsync(0, 1, 10, null);
                      if (future.toCompletableFuture().isDone()) {
                          return future.toCompletableFuture().get();
                      }
                      return future.toCompletableFuture().get(1, TimeUnit.SECONDS);
                  }
              }
              """
          )
        );
    }
}
