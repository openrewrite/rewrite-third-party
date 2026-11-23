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
import org.openrewrite.test.RecipeSpec;
import org.openrewrite.test.RewriteTest;

import static org.openrewrite.xml.Assertions.xml;

class MigrateHazelcastXmlConfigTest implements RewriteTest {

    @Override
    public void defaults(RecipeSpec spec) {
        spec.recipe(new MigrateHazelcastXmlConfig());
    }

    @DocumentExample
    @Test
    void memberConfiguration() {
        rewriteRun(
          //language=xml
          xml(
            """
              <?xml version="1.0" encoding="UTF-8"?>
              <hazelcast xmlns="http://www.hazelcast.com/schema/config"
                         xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance"
                         xsi:schemaLocation="http://www.hazelcast.com/schema/config hazelcast-config-3.9.xsd">
                  <group>
                      <name>orientdb</name>
                      <password>orientdb</password>
                  </group>
                  <management-center enabled="false">http://localhost:8080/mancenter</management-center>
                  <network>
                      <port auto-increment="true">2434</port>
                  </network>
                  <map name="registeredNodes">
                      <backup-count>6</backup-count>
                      <eviction-policy>LRU</eviction-policy>
                      <max-size policy="USED_HEAP_SIZE">256</max-size>
                      <eviction-percentage>25</eviction-percentage>
                      <merge-policy>com.hazelcast.map.merge.LatestUpdateMapMergePolicy</merge-policy>
                  </map>
              </hazelcast>
              """,
            """
              <?xml version="1.0" encoding="UTF-8"?>
              <hazelcast xmlns="http://www.hazelcast.com/schema/config"
                         xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance"
                         xsi:schemaLocation="http://www.hazelcast.com/schema/config hazelcast-config-5.3.xsd">
                  <cluster-name>orientdb</cluster-name>
                  <network>
                      <port auto-increment="true">2434</port>
                  </network>
                  <map name="registeredNodes">
                      <backup-count>6</backup-count>
                      <eviction eviction-policy="LRU" max-size-policy="USED_HEAP_SIZE" size="256"/>
                      <merge-policy>com.hazelcast.spi.merge.LatestUpdateMergePolicy</merge-policy>
                  </map>
              </hazelcast>
              """,
            spec -> spec.path("src/main/resources/hazelcast.xml")
          )
        );
    }

    @Test
    void otherXmlIsLeftAlone() {
        rewriteRun(
          //language=xml
          xml(
            """
              <config>
                  <group>
                      <name>dev</name>
                  </group>
              </config>
              """
          )
        );
    }
}
