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

class MigrateGroupConfigTest implements RewriteTest {

    @Override
    public void defaults(RecipeSpec spec) {
        spec.recipe(new MigrateGroupConfig())
          .parser(JavaParser.fromJavaVersion()
            .classpathFromResources(new InMemoryExecutionContext(), "hazelcast-3", "hazelcast-client-3"))
          .afterTypeValidationOptions(TypeValidation.none());
    }

    @DocumentExample
    @Test
    void groupConfigVariable() {
        rewriteRun(
          //language=java
          java(
            """
              import com.hazelcast.config.Config;
              import com.hazelcast.config.GroupConfig;
              import com.hazelcast.core.Hazelcast;
              import com.hazelcast.core.HazelcastInstance;

              class Manager {
                  static HazelcastInstance instance;

                  static {
                      Config config = new Config();
                      GroupConfig groupConfig = new GroupConfig("apifest-oauth20", System.getProperty("password"));
                      config.setGroupConfig(groupConfig);
                      instance = Hazelcast.newHazelcastInstance(config);
                  }
              }
              """,
            """
              import com.hazelcast.config.Config;
              import com.hazelcast.core.Hazelcast;
              import com.hazelcast.core.HazelcastInstance;

              class Manager {
                  static HazelcastInstance instance;

                  static {
                      Config config = new Config();
                      String clusterName = "apifest-oauth20";
                      config.setClusterName(clusterName);
                      instance = Hazelcast.newHazelcastInstance(config);
                  }
              }
              """
          )
        );
    }

    @Test
    void clientGroupConfig() {
        rewriteRun(
          //language=java
          java(
            """
              import com.hazelcast.client.config.ClientConfig;

              class Client {
                  ClientConfig config(String name, String password) {
                      ClientConfig clientConfig = new ClientConfig();
                      clientConfig.getGroupConfig().setName(name).setPassword(password);
                      return clientConfig;
                  }
              }
              """,
            """
              import com.hazelcast.client.config.ClientConfig;

              class Client {
                  ClientConfig config(String name, String password) {
                      ClientConfig clientConfig = new ClientConfig();
                      clientConfig.setClusterName(name);
                      return clientConfig;
                  }
              }
              """
          )
        );
    }
}
