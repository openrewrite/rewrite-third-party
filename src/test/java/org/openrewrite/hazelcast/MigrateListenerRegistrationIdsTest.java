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
import org.openrewrite.test.TypeValidation;

import static org.openrewrite.java.Assertions.java;

class MigrateListenerRegistrationIdsTest implements RewriteTest {

    @Override
    public void defaults(RecipeSpec spec) {
        spec.recipe(new MigrateListenerRegistrationIds())
          .parser(JavaParser.fromJavaVersion()
            .classpathFromResources(new InMemoryExecutionContext(), "hazelcast-3"))
          .afterTypeValidationOptions(TypeValidation.none());
    }

    @DocumentExample
    @Test
    void fieldHoldingRegistrationId() {
        rewriteRun(
          //language=java
          java(
            """
              import com.hazelcast.core.ITopic;
              import com.hazelcast.core.Message;
              import com.hazelcast.core.MessageListener;

              class Subscriber implements MessageListener<String> {
                  private final ITopic<String> topic;
                  private String registrationId;

                  Subscriber(ITopic<String> topic) {
                      this.topic = topic;
                  }

                  void start() {
                      registrationId = topic.addMessageListener(this);
                  }

                  void stop() {
                      topic.removeMessageListener(registrationId);
                  }

                  @Override
                  public void onMessage(Message<String> message) {
                  }
              }
              """,
            """
              import com.hazelcast.core.ITopic;
              import com.hazelcast.core.Message;
              import com.hazelcast.core.MessageListener;

              import java.util.UUID;

              class Subscriber implements MessageListener<String> {
                  private final ITopic<String> topic;
                  private UUID registrationId;

                  Subscriber(ITopic<String> topic) {
                      this.topic = topic;
                  }

                  void start() {
                      registrationId = topic.addMessageListener(this);
                  }

                  void stop() {
                      topic.removeMessageListener(registrationId);
                  }

                  @Override
                  public void onMessage(Message<String> message) {
                  }
              }
              """
          )
        );
    }

    @Test
    void localVariable() {
        rewriteRun(
          //language=java
          java(
            """
              import com.hazelcast.core.Cluster;
              import com.hazelcast.core.MembershipAdapter;

              class Membership {
                  void watch(Cluster cluster) {
                      String id = cluster.addMembershipListener(new MembershipAdapter());
                      cluster.removeMembershipListener(id);
                  }
              }
              """,
            """
              import com.hazelcast.core.Cluster;
              import com.hazelcast.core.MembershipAdapter;

              import java.util.UUID;

              class Membership {
                  void watch(Cluster cluster) {
                      UUID id = cluster.addMembershipListener(new MembershipAdapter());
                      cluster.removeMembershipListener(id);
                  }
              }
              """
          )
        );
    }

    @Test
    void stringsFromElsewhere() {
        rewriteRun(
          //language=java
          java(
            """
              import com.hazelcast.core.IMap;
              import com.hazelcast.map.listener.MapListener;

              import java.util.Map;

              class Registrations {
                  Map<String, String> ids;

                  String register(IMap<String, String> map, MapListener listener) {
                      return map.addEntryListener(listener, true);
                  }

                  void unregister(IMap<String, String> map, String id) {
                      map.removeEntryListener(id);
                      map.removeEntryListener(ids.get("x"));
                  }
              }
              """,
            """
              import com.hazelcast.core.IMap;
              import com.hazelcast.map.listener.MapListener;

              import java.util.Map;
              import java.util.UUID;

              class Registrations {
                  Map<String, String> ids;

                  String register(IMap<String, String> map, MapListener listener) {
                      return map.addEntryListener(listener, true).toString();
                  }

                  void unregister(IMap<String, String> map, String id) {
                      map.removeEntryListener(UUID.fromString(id));
                      map.removeEntryListener(UUID.fromString(ids.get("x")));
                  }
              }
              """
          )
        );
    }

    @Test
    void mockitoStubbing() {
        rewriteRun(
          spec -> spec.parser(JavaParser.fromJavaVersion()
            .classpathFromResources(new InMemoryExecutionContext(), "hazelcast-3", "mockito-core")),
          //language=java
          java(
            """
              import com.hazelcast.core.IMap;
              import com.hazelcast.map.listener.MapListener;

              import static org.mockito.Mockito.when;

              class RegistrationTest {
                  void stub(IMap<String, String> map, MapListener listener) {
                      String key = "e4b5c3b0-5e0b-4b6e-9c55-6a9b6c3d1a2f";
                      when(map.addLocalEntryListener(listener)).thenReturn(key);
                  }
              }
              """,
            """
              import com.hazelcast.core.IMap;
              import com.hazelcast.map.listener.MapListener;

              import java.util.UUID;

              import static org.mockito.Mockito.when;

              class RegistrationTest {
                  void stub(IMap<String, String> map, MapListener listener) {
                      String key = "e4b5c3b0-5e0b-4b6e-9c55-6a9b6c3d1a2f";
                      when(map.addLocalEntryListener(listener)).thenReturn(UUID.fromString(key));
                  }
              }
              """
          )
        );
    }

    @Nested
    class NoChange {
        @Test
        void unusedRegistrationIdIsLeftAlone() {
            rewriteRun(
              //language=java
              java(
                """
                  import com.hazelcast.core.ITopic;
                  import com.hazelcast.core.MessageListener;

                  class Subscriber {
                      void subscribe(ITopic<String> topic, MessageListener<String> listener) {
                          topic.addMessageListener(listener);
                      }
                  }
                  """
              )
            );
        }
    }
}
