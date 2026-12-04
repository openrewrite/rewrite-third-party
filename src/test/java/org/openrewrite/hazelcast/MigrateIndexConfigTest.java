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

class MigrateIndexConfigTest implements RewriteTest {

    @Override
    public void defaults(RecipeSpec spec) {
        spec.recipe(new MigrateIndexConfig())
          .parser(JavaParser.fromJavaVersion()
            .classpathFromResources(new InMemoryExecutionContext(), "hazelcast-3"))
          .afterTypeValidationOptions(TypeValidation.none());
    }

    @DocumentExample
    @Test
    void indexes() {
        rewriteRun(
          //language=java
          java(
            """
              import com.hazelcast.config.MapConfig;
              import com.hazelcast.config.MapIndexConfig;
              import com.hazelcast.core.IMap;

              class Indexes {
                  void configure(MapConfig config, IMap<String, Object> map, boolean ordered) {
                      config.addMapIndexConfig(new MapIndexConfig("name", false));
                      config.addMapIndexConfig(new MapIndexConfig("age", ordered));
                      map.addIndex("createdAt", true);
                  }
              }
              """,
            """
              import com.hazelcast.config.IndexConfig;
              import com.hazelcast.config.IndexType;
              import com.hazelcast.config.MapConfig;
              import com.hazelcast.core.IMap;

              class Indexes {
                  void configure(MapConfig config, IMap<String, Object> map, boolean ordered) {
                      config.addMapIndexConfig(new IndexConfig(IndexType.HASH, "name"));
                      config.addMapIndexConfig(new IndexConfig(ordered ? IndexType.SORTED : IndexType.HASH, "age"));
                      map.addIndex(IndexType.SORTED, "createdAt");
                  }
              }
              """
          )
        );
    }
}
