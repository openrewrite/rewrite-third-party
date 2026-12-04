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

class MigrateHazelcastInstanceImplementationsTest implements RewriteTest {

    @Override
    public void defaults(RecipeSpec spec) {
        spec.recipe(new MigrateHazelcastInstanceImplementations())
          .parser(JavaParser.fromJavaVersion()
            .classpathFromResources(new InMemoryExecutionContext(), "hazelcast-3"))
          .afterTypeValidationOptions(TypeValidation.none());
    }

    @DocumentExample
    @Test
    void testDouble() {
        rewriteRun(
          //language=java
          java(
            """
              import com.hazelcast.config.Config;
              import com.hazelcast.core.*;
              import com.hazelcast.durableexecutor.DurableExecutorService;
              import com.hazelcast.logging.LoggingService;
              import com.hazelcast.mapreduce.JobTracker;
              import com.hazelcast.quorum.QuorumService;
              import com.hazelcast.ringbuffer.Ringbuffer;
              import com.hazelcast.transaction.*;

              import java.util.Collection;
              import java.util.concurrent.ConcurrentMap;

              class MockHazelcastInstance implements HazelcastInstance {
                  public String getName() { return "name"; }
                  public <E> IQueue<E> getQueue(String s) { return null; }
                  public <E> ITopic<E> getTopic(String s) { return null; }
                  public <E> ISet<E> getSet(String s) { return null; }
                  public <E> IList<E> getList(String s) { return null; }
                  public <K, V> IMap<K, V> getMap(String s) { return null; }
                  public <K, V> ReplicatedMap<K, V> getReplicatedMap(String s) { return null; }
                  public JobTracker getJobTracker(String s) { return null; }
                  public <K, V> MultiMap<K, V> getMultiMap(String s) { return null; }
                  public ILock getLock(String s) { return null; }
                  public <E> Ringbuffer<E> getRingbuffer(String s) { return null; }
                  public <E> ITopic<E> getReliableTopic(String s) { return null; }
                  public Cluster getCluster() { return null; }
                  public Endpoint getLocalEndpoint() { return null; }
                  public IExecutorService getExecutorService(String s) { return null; }
                  public DurableExecutorService getDurableExecutorService(String s) { return null; }
                  public <T> T executeTransaction(TransactionalTask<T> task) throws TransactionException { return null; }
                  public <T> T executeTransaction(TransactionOptions options, TransactionalTask<T> task) throws TransactionException { return null; }
                  public TransactionContext newTransactionContext() { return null; }
                  public TransactionContext newTransactionContext(TransactionOptions options) { return null; }
                  public IdGenerator getIdGenerator(String s) { return null; }
                  public IAtomicLong getAtomicLong(String s) { return null; }
                  public <E> IAtomicReference<E> getAtomicReference(String s) { return null; }
                  public ICountDownLatch getCountDownLatch(String s) { return null; }
                  public ISemaphore getSemaphore(String s) { return null; }
                  public Collection<DistributedObject> getDistributedObjects() { return null; }
                  public String addDistributedObjectListener(DistributedObjectListener listener) { return null; }
                  public boolean removeDistributedObjectListener(String s) { return false; }
                  public Config getConfig() { return null; }
                  public PartitionService getPartitionService() { return null; }
                  public QuorumService getQuorumService() { return null; }
                  public ClientService getClientService() { return null; }
                  public LoggingService getLoggingService() { return null; }
                  public LifecycleService getLifecycleService() { return null; }
                  public <T extends DistributedObject> T getDistributedObject(String s, String s1) { return null; }
                  public ConcurrentMap<String, Object> getUserContext() { return null; }
                  public HazelcastXAResource getXAResource() { return null; }
                  public ICacheManager getCacheManager() { return null; }
                  public void shutdown() { }
              }
              """,
            """
              import com.hazelcast.cardinality.CardinalityEstimator;
              import com.hazelcast.config.Config;
              import com.hazelcast.core.*;
              import com.hazelcast.cp.CPSubsystem;
              import com.hazelcast.crdt.pncounter.PNCounter;
              import com.hazelcast.dataconnection.DataConnectionService;
              import com.hazelcast.durableexecutor.DurableExecutorService;
              import com.hazelcast.flakeidgen.FlakeIdGenerator;
              import com.hazelcast.jet.JetService;
              import com.hazelcast.logging.LoggingService;
              import com.hazelcast.ringbuffer.Ringbuffer;
              import com.hazelcast.scheduledexecutor.IScheduledExecutorService;
              import com.hazelcast.splitbrainprotection.SplitBrainProtectionService;
              import com.hazelcast.sql.SqlService;
              import com.hazelcast.transaction.*;

              import java.util.Collection;
              import java.util.UUID;
              import java.util.concurrent.ConcurrentMap;

              class MockHazelcastInstance implements HazelcastInstance {
                  public String getName() { return "name"; }
                  public <E> IQueue<E> getQueue(String s) { return null; }
                  public <E> ITopic<E> getTopic(String s) { return null; }
                  public <E> ISet<E> getSet(String s) { return null; }
                  public <E> IList<E> getList(String s) { return null; }
                  public <K, V> IMap<K, V> getMap(String s) { return null; }
                  public <K, V> ReplicatedMap<K, V> getReplicatedMap(String s) { return null; }
                  public <K, V> MultiMap<K, V> getMultiMap(String s) { return null; }
                  public <E> Ringbuffer<E> getRingbuffer(String s) { return null; }
                  public <E> ITopic<E> getReliableTopic(String s) { return null; }
                  public Cluster getCluster() { return null; }
                  public Endpoint getLocalEndpoint() { return null; }
                  public IExecutorService getExecutorService(String s) { return null; }
                  public DurableExecutorService getDurableExecutorService(String s) { return null; }
                  public <T> T executeTransaction(TransactionalTask<T> task) throws TransactionException { return null; }
                  public <T> T executeTransaction(TransactionOptions options, TransactionalTask<T> task) throws TransactionException { return null; }
                  public TransactionContext newTransactionContext() { return null; }
                  public TransactionContext newTransactionContext(TransactionOptions options) { return null; }
                  public Collection<DistributedObject> getDistributedObjects() { return null; }
                  public UUID addDistributedObjectListener(DistributedObjectListener listener) { return null; }
                  public boolean removeDistributedObjectListener(UUID s) { return false; }
                  public Config getConfig() { return null; }
                  public PartitionService getPartitionService() { return null; }
                  public ClientService getClientService() { return null; }
                  public LoggingService getLoggingService() { return null; }
                  public LifecycleService getLifecycleService() { return null; }
                  public <T extends DistributedObject> T getDistributedObject(String s, String s1) { return null; }
                  public ConcurrentMap<String, Object> getUserContext() { return null; }
                  public HazelcastXAResource getXAResource() { return null; }
                  public ICacheManager getCacheManager() { return null; }
                  public void shutdown() { }

                  @Override
                  public FlakeIdGenerator getFlakeIdGenerator(String name) {
                      throw new UnsupportedOperationException();
                  }

                  @Override
                  public SplitBrainProtectionService getSplitBrainProtectionService() {
                      throw new UnsupportedOperationException();
                  }

                  @Override
                  public CardinalityEstimator getCardinalityEstimator(String name) {
                      throw new UnsupportedOperationException();
                  }

                  @Override
                  public PNCounter getPNCounter(String name) {
                      throw new UnsupportedOperationException();
                  }

                  @Override
                  public IScheduledExecutorService getScheduledExecutorService(String name) {
                      throw new UnsupportedOperationException();
                  }

                  @Override
                  public CPSubsystem getCPSubsystem() {
                      throw new UnsupportedOperationException();
                  }

                  @Override
                  public SqlService getSql() {
                      throw new UnsupportedOperationException();
                  }

                  @Override
                  public JetService getJet() {
                      throw new UnsupportedOperationException();
                  }

                  public DataConnectionService getDataConnectionService() {
                      throw new UnsupportedOperationException();
                  }
              }
              """
          )
        );
    }
}
