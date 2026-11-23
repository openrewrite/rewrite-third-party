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

class MigrateEntryProcessorsTest implements RewriteTest {

    @Override
    public void defaults(RecipeSpec spec) {
        spec.recipe(new MigrateEntryProcessors())
          .parser(JavaParser.fromJavaVersion()
            .classpathFromResources(new InMemoryExecutionContext(), "hazelcast-3"))
          .afterTypeValidationOptions(TypeValidation.none());
    }

    @DocumentExample
    @Test
    void abstractEntryProcessorWithoutBackup() {
        rewriteRun(
          //language=java
          java(
            """
              import com.hazelcast.map.AbstractEntryProcessor;

              import java.util.Map;

              class Increment extends AbstractEntryProcessor<String, Integer> {
                  Increment() {
                      super(false);
                  }

                  @Override
                  public Object process(Map.Entry<String, Integer> entry) {
                      entry.setValue(entry.getValue() + 1);
                      return null;
                  }
              }
              """,
            """
              import com.hazelcast.map.EntryProcessor;

              import java.util.Map;

              class Increment implements EntryProcessor<String, Integer, Object> {
                  Increment() {
                  }

                  @Override
                  public Object process(Map.Entry<String, Integer> entry) {
                      entry.setValue(entry.getValue() + 1);
                      return null;
                  }

                  @Override
                  public EntryProcessor<String, Integer, Object> getBackupProcessor() {
                      return null;
                  }
              }
              """
          )
        );
    }

    @Test
    void abstractEntryProcessorWithBackup() {
        rewriteRun(
          //language=java
          java(
            """
              import com.hazelcast.map.AbstractEntryProcessor;

              import java.io.Serializable;
              import java.util.Map;

              class Reset extends AbstractEntryProcessor<String, Integer> implements Serializable {
                  @Override
                  public Object process(Map.Entry<String, Integer> entry) {
                      entry.setValue(0);
                      return null;
                  }
              }
              """,
            """
              import com.hazelcast.map.EntryProcessor;

              import java.io.Serializable;
              import java.util.Map;

              class Reset implements EntryProcessor<String, Integer, Object>, Serializable {
                  @Override
                  public Object process(Map.Entry<String, Integer> entry) {
                      entry.setValue(0);
                      return null;
                  }
              }
              """
          )
        );
    }

    @Test
    void entryProcessorImplementation() {
        rewriteRun(
          //language=java
          java(
            """
              import com.hazelcast.map.EntryBackupProcessor;
              import com.hazelcast.map.EntryProcessor;

              import java.util.Map;

              class Read implements EntryProcessor<String, Integer> {
                  @Override
                  public Object process(Map.Entry<String, Integer> entry) {
                      return entry.getValue();
                  }

                  @Override
                  public EntryBackupProcessor<String, Integer> getBackupProcessor() {
                      return null;
                  }
              }
              """,
            """
              import com.hazelcast.map.EntryProcessor;

              import java.util.Map;

              class Read implements EntryProcessor<String, Integer, Object> {
                  @Override
                  public Object process(Map.Entry<String, Integer> entry) {
                      return entry.getValue();
                  }

                  @Override
                  public EntryProcessor<String, Integer, Object> getBackupProcessor() {
                      return null;
                  }
              }
              """
          )
        );
    }

    @Test
    void entryProcessorTypesOfFieldsAndAnonymousClasses() {
        rewriteRun(
          //language=java
          java(
            """
              import com.hazelcast.core.IMap;
              import com.hazelcast.map.EntryBackupProcessor;
              import com.hazelcast.map.EntryProcessor;

              import java.util.Map;

              class Circuit {
                  private static final EntryProcessor<String, Integer> READ = new EntryProcessor<String, Integer>() {
                      @Override
                      public Object process(Map.Entry<String, Integer> entry) {
                          return entry.getValue();
                      }

                      @Override
                      public EntryBackupProcessor<String, Integer> getBackupProcessor() {
                          return null;
                      }
                  };

                  Object read(IMap<String, Integer> map, String key, EntryProcessor<String, Integer> processor) {
                      return map.executeOnKey(key, processor);
                  }
              }
              """,
            """
              import com.hazelcast.core.IMap;
              import com.hazelcast.map.EntryProcessor;

              import java.util.Map;

              class Circuit {
                  private static final EntryProcessor<String, Integer, Object> READ = new EntryProcessor<String, Integer, Object>() {
                      @Override
                      public Object process(Map.Entry<String, Integer> entry) {
                          return entry.getValue();
                      }

                      @Override
                      public EntryProcessor<String, Integer, Object> getBackupProcessor() {
                          return null;
                      }
                  };

                  Object read(IMap<String, Integer> map, String key, EntryProcessor<String, Integer, Object> processor) {
                      return map.executeOnKey(key, processor);
                  }
              }
              """
          )
        );
    }
}
