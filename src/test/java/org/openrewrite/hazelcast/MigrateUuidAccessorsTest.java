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

class MigrateUuidAccessorsTest implements RewriteTest {

    @Override
    public void defaults(RecipeSpec spec) {
        spec.recipe(new MigrateUuidAccessors())
          .parser(JavaParser.fromJavaVersion()
            .classpathFromResources(new InMemoryExecutionContext(), "hazelcast-3"))
          .afterTypeValidationOptions(TypeValidation.none());
    }

    @DocumentExample
    @Test
    void keepStringUuids() {
        rewriteRun(
          //language=java
          java(
            """
              import com.hazelcast.core.Member;

              import java.util.Map;

              class Members {
                  boolean isLocal(Member member, Member local, Map<String, Member> byId, String id) {
                      String uuid = member.getUuid();
                      byId.put(member.getUuid(), member);
                      System.out.println("member " + member.getUuid());
                      return member.getUuid().equals(id) || member.getUuid().toString().equals(local.getUuid());
                  }
              }
              """,
            """
              import com.hazelcast.core.Member;

              import java.util.Map;

              class Members {
                  boolean isLocal(Member member, Member local, Map<String, Member> byId, String id) {
                      String uuid = member.getUuid().toString();
                      byId.put(member.getUuid().toString(), member);
                      System.out.println("member " + member.getUuid());
                      return member.getUuid().toString().equals(id) || member.getUuid().toString().equals(local.getUuid().toString());
                  }
              }
              """
          )
        );
    }
}
