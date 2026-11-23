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

class MigrateMemberAttributesTest implements RewriteTest {

    @Override
    public void defaults(RecipeSpec spec) {
        spec.recipe(new MigrateMemberAttributes())
          .parser(JavaParser.fromJavaVersion()
            .classpathFromResources(new InMemoryExecutionContext(), "hazelcast-3"))
          .afterTypeValidationOptions(TypeValidation.none());
    }

    @DocumentExample
    @Test
    void stringAndTypedAttributes() {
        rewriteRun(
          //language=java
          java(
            """
              import com.hazelcast.config.MemberAttributeConfig;
              import com.hazelcast.core.Member;

              class Attributes {
                  void configure(MemberAttributeConfig config, boolean leader, int port) {
                      config.setStringAttribute("host", "localhost");
                      config.setBooleanAttribute("leader", leader);
                      config.setIntAttribute("port", port);
                  }

                  boolean read(Member member) {
                      String host = member.getStringAttribute("host");
                      return member.getBooleanAttribute("leader") && member.getIntAttribute("port") > 0;
                  }
              }
              """,
            """
              import com.hazelcast.config.MemberAttributeConfig;
              import com.hazelcast.core.Member;

              class Attributes {
                  void configure(MemberAttributeConfig config, boolean leader, int port) {
                      config.setAttribute("host", "localhost");
                      config.setAttribute("leader", String.valueOf(leader));
                      config.setAttribute("port", String.valueOf(port));
                  }

                  boolean read(Member member) {
                      String host = member.getAttribute("host");
                      return Boolean.valueOf(member.getAttribute("leader")) && Integer.valueOf(member.getAttribute("port")) > 0;
                  }
              }
              """
          )
        );
    }
}
