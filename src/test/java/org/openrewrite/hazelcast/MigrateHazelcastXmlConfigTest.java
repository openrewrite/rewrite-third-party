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
                      <per-entry-stats-enabled>true</per-entry-stats-enabled>
                  </map>
              </hazelcast>
              """,
            spec -> spec.path("src/main/resources/hazelcast.xml")
          )
        );
    }

    @Test
    void mergePoliciesComparingEntryStatistics() {
        rewriteRun(
          //language=xml
          xml(
            """
              <hazelcast xmlns="http://www.hazelcast.com/schema/config">
                  <map name="hits">
                      <merge-policy batch-size="100">HigherHitsMergePolicy</merge-policy>
                  </map>
                  <map name="absent">
                      <merge-policy>com.hazelcast.map.merge.PutIfAbsentMapMergePolicy</merge-policy>
                  </map>
                  <replicatedmap name="updates">
                      <merge-policy>com.hazelcast.replicatedmap.merge.LatestUpdateMapMergePolicy</merge-policy>
                  </replicatedmap>
              </hazelcast>
              """,
            """
              <hazelcast xmlns="http://www.hazelcast.com/schema/config">
                  <map name="hits">
                      <merge-policy batch-size="100">HigherHitsMergePolicy</merge-policy>
                      <per-entry-stats-enabled>true</per-entry-stats-enabled>
                  </map>
                  <map name="absent">
                      <merge-policy>com.hazelcast.spi.merge.PutIfAbsentMergePolicy</merge-policy>
                  </map>
                  <replicatedmap name="updates">
                      <merge-policy>com.hazelcast.spi.merge.LatestUpdateMergePolicy</merge-policy>
                  </replicatedmap>
              </hazelcast>
              """,
            spec -> spec.path("src/main/resources/hazelcast.xml")
          )
        );
    }

    @Test
    void servicesAndJobTrackers() {
        rewriteRun(
          //language=xml
          xml(
            """
              <hazelcast xmlns="http://www.hazelcast.com/schema/config">
                  <jobtracker name="default">
                      <max-thread-size>0</max-thread-size>
                  </jobtracker>
                  <serialization>
                      <portable-version>0</portable-version>
                  </serialization>

                  <services enable-defaults="true"/>

              </hazelcast>
              """,
            """
              <hazelcast xmlns="http://www.hazelcast.com/schema/config">
                  <serialization>
                      <portable-version>0</portable-version>
                  </serialization>

              </hazelcast>
              """,
            spec -> spec.path("src/main/resources/hazelcast.xml")
          )
        );
    }

    @Test
    void quorumsBecomeSplitBrainProtection() {
        rewriteRun(
          //language=xml
          xml(
            """
              <hazelcast xmlns="http://www.hazelcast.com/schema/config">
                  <quorum enabled="true" name="three">
                      <quorum-size>3</quorum-size>
                      <quorum-type>READ_WRITE</quorum-type>
                      <quorum-listeners>
                          <quorum-listener>com.acme.QuorumListener</quorum-listener>
                      </quorum-listeners>
                      <recently-active-quorum heartbeat-tolerance-millis="60000"/>
                  </quorum>
                  <quorum enabled="true" name="custom">
                      <quorum-size>2</quorum-size>
                      <quorum-function-class-name>com.acme.QuorumFunction</quorum-function-class-name>
                  </quorum>
                  <map name="orders">
                      <quorum-ref>three</quorum-ref>
                  </map>
              </hazelcast>
              """,
            """
              <hazelcast xmlns="http://www.hazelcast.com/schema/config">
                  <split-brain-protection enabled="true" name="three">
                      <minimum-cluster-size>3</minimum-cluster-size>
                      <protect-on>READ_WRITE</protect-on>
                      <listeners>
                          <listener>com.acme.QuorumListener</listener>
                      </listeners>
                      <recently-active-split-brain-protection heartbeat-tolerance-millis="60000"/>
                  </split-brain-protection>
                  <split-brain-protection enabled="true" name="custom">
                      <minimum-cluster-size>2</minimum-cluster-size>
                      <function-class-name>com.acme.QuorumFunction</function-class-name>
                  </split-brain-protection>
                  <map name="orders">
                      <split-brain-protection-ref>three</split-brain-protection-ref>
                  </map>
              </hazelcast>
              """,
            spec -> spec.path("src/main/resources/hazelcast.xml")
          )
        );
    }

    @Test
    void settingsHazelcast4Dropped() {
        rewriteRun(
          //language=xml
          xml(
            """
              <hazelcast xmlns="http://www.hazelcast.com/schema/config">
                  <map name="products">
                      <optimize-queries>true</optimize-queries>
                  </map>
                  <map name="prices">
                      <optimize-queries>false</optimize-queries>
                      <backup-count>1</backup-count>
                  </map>
                  <replicatedmap name="sessions">
                      <concurrency-level>32</concurrency-level>
                      <replication-delay-millis>100</replication-delay-millis>
                      <in-memory-format>OBJECT</in-memory-format>
                  </replicatedmap>
              </hazelcast>
              """,
            """
              <hazelcast xmlns="http://www.hazelcast.com/schema/config">
                  <map name="products">
                      <cache-deserialized-values>ALWAYS</cache-deserialized-values>
                  </map>
                  <map name="prices">
                      <backup-count>1</backup-count>
                  </map>
                  <replicatedmap name="sessions">
                      <in-memory-format>OBJECT</in-memory-format>
                  </replicatedmap>
              </hazelcast>
              """,
            spec -> spec.path("src/main/resources/hazelcast.xml")
          )
        );
    }

    @Nested
    class NoChange {
        @Test
        void customServicesAreLeftForAPerson() {
            rewriteRun(
              //language=xml
              xml(
                """
                  <hazelcast xmlns="http://www.hazelcast.com/schema/config">
                      <services>
                          <service enabled="true">
                              <name>counter-service</name>
                              <class-name>com.acme.CounterService</class-name>
                          </service>
                      </services>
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
}
