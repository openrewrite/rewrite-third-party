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

import lombok.Getter;
import org.jspecify.annotations.Nullable;
import org.openrewrite.ExecutionContext;
import org.openrewrite.Preconditions;
import org.openrewrite.Recipe;
import org.openrewrite.TreeVisitor;
import org.openrewrite.java.JavaIsoVisitor;
import org.openrewrite.java.JavaTemplate;
import org.openrewrite.java.search.UsesType;
import org.openrewrite.java.tree.*;

import org.openrewrite.internal.ListUtils;

import java.util.*;


public class MigrateHazelcastInstanceImplementations extends Recipe {

    private static final String HAZELCAST_INSTANCE = "com.hazelcast.core.HazelcastInstance";

    /**
     * Methods Hazelcast 4.0 removed from {@code HazelcastInstance}, by name and number of parameters.
     */
    private static final Set<String> REMOVED = new HashSet<>(Arrays.asList(
            "getLock/1", "getIdGenerator/1", "getAtomicLong/1", "getAtomicReference/1", "getCountDownLatch/1",
            "getSemaphore/1", "getJobTracker/1", "getQuorumService/0"));

    /**
     * Every abstract method of the Hazelcast 5 {@code HazelcastInstance}, as the stub that implements it, with the
     * types the stub needs imported.
     */
    private static final List<Stub> STUBS = Arrays.asList(
            new Stub("getName/0", "public String getName()"),
            new Stub("getQueue/1", "public <E> IQueue<E> getQueue(String name)", "com.hazelcast.collection.IQueue"),
            new Stub("getTopic/1", "public <E> ITopic<E> getTopic(String name)", "com.hazelcast.topic.ITopic"),
            new Stub("getSet/1", "public <E> ISet<E> getSet(String name)", "com.hazelcast.collection.ISet"),
            new Stub("getList/1", "public <E> IList<E> getList(String name)", "com.hazelcast.collection.IList"),
            new Stub("getMap/1", "public <K, V> IMap<K, V> getMap(String name)", "com.hazelcast.map.IMap"),
            new Stub("getReplicatedMap/1", "public <K, V> ReplicatedMap<K, V> getReplicatedMap(String name)", "com.hazelcast.replicatedmap.ReplicatedMap"),
            new Stub("getMultiMap/1", "public <K, V> MultiMap<K, V> getMultiMap(String name)", "com.hazelcast.multimap.MultiMap"),
            new Stub("getRingbuffer/1", "public <E> Ringbuffer<E> getRingbuffer(String name)", "com.hazelcast.ringbuffer.Ringbuffer"),
            new Stub("getReliableTopic/1", "public <E> ITopic<E> getReliableTopic(String name)", "com.hazelcast.topic.ITopic"),
            new Stub("getCluster/0", "public Cluster getCluster()", "com.hazelcast.cluster.Cluster"),
            new Stub("getLocalEndpoint/0", "public Endpoint getLocalEndpoint()", "com.hazelcast.cluster.Endpoint"),
            new Stub("getExecutorService/1", "public IExecutorService getExecutorService(String name)", "com.hazelcast.core.IExecutorService"),
            new Stub("getDurableExecutorService/1", "public DurableExecutorService getDurableExecutorService(String name)", "com.hazelcast.durableexecutor.DurableExecutorService"),
            new Stub("executeTransaction/1", "public <T> T executeTransaction(TransactionalTask<T> task) throws TransactionException", "com.hazelcast.transaction.TransactionalTask", "com.hazelcast.transaction.TransactionException"),
            new Stub("executeTransaction/2", "public <T> T executeTransaction(TransactionOptions options, TransactionalTask<T> task) throws TransactionException", "com.hazelcast.transaction.TransactionOptions", "com.hazelcast.transaction.TransactionalTask", "com.hazelcast.transaction.TransactionException"),
            new Stub("newTransactionContext/0", "public TransactionContext newTransactionContext()", "com.hazelcast.transaction.TransactionContext"),
            new Stub("newTransactionContext/1", "public TransactionContext newTransactionContext(TransactionOptions options)", "com.hazelcast.transaction.TransactionContext", "com.hazelcast.transaction.TransactionOptions"),
            new Stub("getFlakeIdGenerator/1", "public FlakeIdGenerator getFlakeIdGenerator(String name)", "com.hazelcast.flakeidgen.FlakeIdGenerator"),
            new Stub("getDistributedObjects/0", "public Collection<DistributedObject> getDistributedObjects()", "java.util.Collection", "com.hazelcast.core.DistributedObject"),
            new Stub("addDistributedObjectListener/1", "public UUID addDistributedObjectListener(DistributedObjectListener listener)", "java.util.UUID", "com.hazelcast.core.DistributedObjectListener"),
            new Stub("removeDistributedObjectListener/1", "public boolean removeDistributedObjectListener(UUID registrationId)", "java.util.UUID"),
            new Stub("getConfig/0", "public Config getConfig()", "com.hazelcast.config.Config"),
            new Stub("getPartitionService/0", "public PartitionService getPartitionService()", "com.hazelcast.partition.PartitionService"),
            new Stub("getSplitBrainProtectionService/0", "public SplitBrainProtectionService getSplitBrainProtectionService()", "com.hazelcast.splitbrainprotection.SplitBrainProtectionService"),
            new Stub("getClientService/0", "public ClientService getClientService()", "com.hazelcast.client.ClientService"),
            new Stub("getLoggingService/0", "public LoggingService getLoggingService()", "com.hazelcast.logging.LoggingService"),
            new Stub("getLifecycleService/0", "public LifecycleService getLifecycleService()", "com.hazelcast.core.LifecycleService"),
            new Stub("getDistributedObject/2", "public <T extends DistributedObject> T getDistributedObject(String serviceName, String name)", "com.hazelcast.core.DistributedObject"),
            new Stub("getUserContext/0", "public ConcurrentMap<String, Object> getUserContext()", "java.util.concurrent.ConcurrentMap"),
            new Stub("getXAResource/0", "public HazelcastXAResource getXAResource()", "com.hazelcast.transaction.HazelcastXAResource"),
            new Stub("getCacheManager/0", "public ICacheManager getCacheManager()", "com.hazelcast.core.ICacheManager"),
            new Stub("getCardinalityEstimator/1", "public CardinalityEstimator getCardinalityEstimator(String name)", "com.hazelcast.cardinality.CardinalityEstimator"),
            new Stub("getPNCounter/1", "public PNCounter getPNCounter(String name)", "com.hazelcast.crdt.pncounter.PNCounter"),
            new Stub("getScheduledExecutorService/1", "public IScheduledExecutorService getScheduledExecutorService(String name)", "com.hazelcast.scheduledexecutor.IScheduledExecutorService"),
            new Stub("getCPSubsystem/0", "public CPSubsystem getCPSubsystem()", "com.hazelcast.cp.CPSubsystem"),
            new Stub("getSql/0", "public SqlService getSql()", "com.hazelcast.sql.SqlService"),
            new Stub("getJet/0", "public JetService getJet()", "com.hazelcast.jet.JetService"),
            new Stub("shutdown/0", "public void shutdown()"));

    /**
     * Abstract in {@code HazelcastInstance} since Hazelcast 5.6. The stub has no {@code @Override}, so that it also
     * compiles against Hazelcast 5.3 to 5.5, where {@code DataConnectionService} exists but the method does not.
     */
    private static final String DATA_CONNECTION_SERVICE = "getDataConnectionService/0";

    /**
     * The types of the methods Hazelcast 4.0 removed, whose imports are left unused once the methods are gone.
     */
    private static final List<String> REMOVED_TYPES = Arrays.asList(
            "com.hazelcast.core.ILock", "com.hazelcast.core.IdGenerator", "com.hazelcast.core.IAtomicLong",
            "com.hazelcast.core.IAtomicReference", "com.hazelcast.core.ICountDownLatch", "com.hazelcast.core.ISemaphore",
            "com.hazelcast.mapreduce.JobTracker", "com.hazelcast.quorum.QuorumService");

    @Getter
    final String displayName = "Update classes that implement `HazelcastInstance`";

    @Getter
    final String description = "Hazelcast 4.0 removed the `HazelcastInstance` methods for locks, ID generators, CP data structures, " +
            "MapReduce and quorums, changed listener registration IDs from `String` to `UUID`, and Hazelcast 4 and " +
            "5 added methods such as `getCPSubsystem()`, `getSql()` and `getJet()`. In a class that implements " +
            "`HazelcastInstance`, such as a test double, this removes the methods that no longer exist, changes " +
            "registration IDs to `UUID`, and adds the missing methods, each throwing `UnsupportedOperationException`.";

    @Override
    public TreeVisitor<?, ExecutionContext> getVisitor() {
        return Preconditions.check(new UsesType<>(HAZELCAST_INSTANCE, false), new JavaIsoVisitor<ExecutionContext>() {
            @Override
            public J.ClassDeclaration visitClassDeclaration(J.ClassDeclaration classDecl, ExecutionContext ctx) {
                J.ClassDeclaration c = super.visitClassDeclaration(classDecl, ctx);
                if (!implementsHazelcastInstance(c) || c.hasModifier(J.Modifier.Type.Abstract) ||
                    c.getKind() != J.ClassDeclaration.Kind.Type.Class) {
                    return c;
                }

                Set<String> declared = new HashSet<>();
                c = c.withBody(c.getBody().withStatements(ListUtils.map(c.getBody().getStatements(), statement -> {
                    if (!(statement instanceof J.MethodDeclaration)) {
                        return statement;
                    }
                    J.MethodDeclaration method = (J.MethodDeclaration) statement;
                    String key = key(method);
                    if (REMOVED.contains(key)) {
                        return null;
                    }
                    declared.add(key);
                    if ("addDistributedObjectListener/1".equals(key) && TypeUtils.isString(returnType(method))) {
                        return withUuidReturnType(method);
                    }
                    if ("removeDistributedObjectListener/1".equals(key)) {
                        return withUuidParameter(method);
                    }
                    return method;
                })));

                List<Stub> missing = new ArrayList<>();
                for (Stub stub : STUBS) {
                    if (!declared.contains(stub.key)) {
                        missing.add(stub);
                    }
                }
                for (String type : REMOVED_TYPES) {
                    maybeRemoveImport(type);
                }
                if (declared.contains("addDistributedObjectListener/1") || declared.contains("removeDistributedObjectListener/1")) {
                    maybeAddImport("java.util.UUID");
                }
                for (Stub stub : missing) {
                    c = JavaTemplate.builder("@Override\n" + stub.signature + " {\n    throw new UnsupportedOperationException();\n}")
                            .imports(stub.imports)
                            .javaParser(Hazelcast5Parser.parser(ctx))
                            .build()
                            .apply(updateCursor(c), c.getBody().getCoordinates().lastStatement());
                    for (String type : stub.imports) {
                        maybeAddImport(type);
                    }
                }
                if (!declared.contains(DATA_CONNECTION_SERVICE)) {
                    c = JavaTemplate.builder("public DataConnectionService getDataConnectionService() {\n    throw new UnsupportedOperationException();\n}")
                            .imports("com.hazelcast.dataconnection.DataConnectionService")
                            .javaParser(Hazelcast5Parser.parser(ctx))
                            .build()
                            .apply(updateCursor(c), c.getBody().getCoordinates().lastStatement());
                    maybeAddImport("com.hazelcast.dataconnection.DataConnectionService");
                }
                return c;
            }

        });
    }

    private static boolean implementsHazelcastInstance(J.ClassDeclaration classDecl) {
        if (classDecl.getImplements() == null) {
            return false;
        }
        for (TypeTree implemented : classDecl.getImplements()) {
            if (TypeUtils.isOfClassType(implemented.getType(), HAZELCAST_INSTANCE)) {
                return true;
            }
        }
        return false;
    }

    private static String key(J.MethodDeclaration method) {
        int parameters = 0;
        for (Statement parameter : method.getParameters()) {
            if (!(parameter instanceof J.Empty)) {
                parameters++;
            }
        }
        return method.getSimpleName() + "/" + parameters;
    }

    private static @Nullable JavaType returnType(J.MethodDeclaration method) {
        return method.getReturnTypeExpression() == null ? null : method.getReturnTypeExpression().getType();
    }

    private static J.MethodDeclaration withUuidReturnType(J.MethodDeclaration method) {
        TypeTree returnType = method.getReturnTypeExpression();
        if (returnType == null) {
            return method;
        }
        return method.withReturnTypeExpression(Uuids.identifier(returnType.getPrefix()));
    }

    private static J.MethodDeclaration withUuidParameter(J.MethodDeclaration method) {
        return method.withParameters(ListUtils.map(method.getParameters(), parameter -> {
            if (parameter instanceof J.VariableDeclarations && TypeUtils.isString(((J.VariableDeclarations) parameter).getType())) {
                return Uuids.declaredAsUuid((J.VariableDeclarations) parameter);
            }
            return parameter;
        }));
    }

    private static final class Stub {
        final String key;
        final String signature;
        final String[] imports;

        Stub(String key, String signature, String... imports) {
            this.key = key;
            this.signature = signature;
            this.imports = imports;
        }
    }
}
