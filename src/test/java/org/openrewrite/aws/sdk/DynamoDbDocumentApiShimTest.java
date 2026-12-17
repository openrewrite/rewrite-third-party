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
package org.openrewrite.aws.sdk;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.model.*;

import javax.tools.*;
import java.io.IOException;
import java.lang.reflect.Proxy;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.function.Function;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Compiles the generated {@code DynamoDbDocumentApi} and runs it: its expression builder must build what v1's
 * {@code xspec} built, and its Document API must send v2 requests with what v1 sent.
 */
class DynamoDbDocumentApiShimTest {

    @TempDir
    Path tmp;

    /**
     * The same code, compiled once against v1's {@code xspec} and once against the generated class.
     */
    private static final String XSPEC_DRIVER = """
      package com.acme;

      import __IMPORTS__;

      import java.util.*;

      public class XspecDriver implements java.util.function.Supplier<List<Object>> {
          @Override
          public List<Object> get() {
              List<Object> out = new ArrayList<>();
              UpdateItemExpressionSpec update = new ExpressionSpecBuilder()
                  .addUpdate(S("status").set("PENDING_DELETE"))
                  .addUpdate(N("count").add(1))
                  .addUpdate(SS("tags").append("a", "b"))
                  .addUpdate(M("contacts.work").set(M("contacts.work").ifNotExists(Collections.emptyMap())))
                  .addUpdate(L("history").set(L("history").listAppend("x")))
                  .addUpdate(S("gone").remove())
                  .withCondition(attribute_exists("pk")
                      .and(S("status").ne("PENDING_DELETE"))
                      .and(parenthesize(M("cert").notExists().or(S("cert.value").eq("NOT_CERTIFIED")))))
                  .buildForUpdate();
              out.add(update.getUpdateExpression());
              out.add(update.getConditionExpression());
              out.add(new TreeMap<>(update.getNameMap()));
              out.add(String.valueOf(update.getValueMap() == null ? null : new TreeMap<>(update.getValueMap())));
              QueryExpressionSpec query = new ExpressionSpecBuilder()
                  .withKeyCondition(S("pk").eq("p1"))
                  .withCondition(S("sk").beginsWith("Namespace#").and(N("n").between(1, 5)))
                  .addProjection("pk")
                  .addProjections("a.b[2]", "c")
                  .buildForQuery();
              out.add(query.getKeyConditionExpression());
              out.add(query.getFilterExpression());
              out.add(query.getProjectionExpression());
              out.add(new TreeMap<>(query.getNameMap()));
              out.add(String.valueOf(new TreeMap<>(query.getValueMap())));
              ScanExpressionSpec scan = new ExpressionSpecBuilder()
                  .withCondition(S("s").in("a", "b").or(BOOL("flag").eq(true)).and(NULL("x").exists()))
                  .buildForScan();
              out.add(scan.getFilterExpression());
              out.add(String.valueOf(new TreeMap<>(scan.getValueMap())));
              return out;
          }
      }
      """;

    @Test
    void expressionBuilderBuildsWhatV1Built() throws Exception {
        List<Object> v1 = run(XSPEC_DRIVER.replace("__IMPORTS__",
                "com.amazonaws.services.dynamodbv2.xspec.*;\nimport static com.amazonaws.services.dynamodbv2.xspec.ExpressionSpecBuilder.*"),
          "com.acme.XspecDriver", false);
        List<Object> shim = run(XSPEC_DRIVER.replace("__IMPORTS__",
                "com.acme.DynamoDbDocumentApi.*;\nimport static com.acme.DynamoDbDocumentApi.ExpressionSpecBuilder.*"),
          "com.acme.XspecDriver", true);
        assertThat(shim).containsExactlyElementsOf(v1);
        assertThat(v1.get(0)).asString().startsWith("SET #0 = :0");
    }

    private static final String DOCUMENT_DRIVER = """
      package com.acme;

      import com.acme.DynamoDbDocumentApi.*;
      import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
      import software.amazon.awssdk.services.dynamodb.model.ReturnConsumedCapacity;

      import java.util.*;

      import static com.acme.DynamoDbDocumentApi.ExpressionSpecBuilder.*;

      public class DocumentDriver implements java.util.function.Function<DynamoDbClient, List<Object>> {
          @Override
          public List<Object> apply(DynamoDbClient client) {
              List<Object> out = new ArrayList<>();
              Table table = new DynamoDB(client).getTable("Person");

              // an index query with a hash key and an expression spec, paged
              ItemCollection<QueryOutcome> items = table.getIndex("gsi").query(new QuerySpec()
                  .withHashKey("namespacedId", "n1")
                  .withExpressionSpec(new ExpressionSpecBuilder()
                      .withCondition(S("SK").eq("Namespace#a"))
                      .addProjection("PK")
                      .buildForQuery()));
              List<Integer> seen = new ArrayList<>();
              items.registerLowLevelResultListener(new LowLevelResultListener<QueryOutcome>() {
                  @Override
                  public void onLowLevelResult(QueryOutcome outcome) {
                      seen.add(outcome.getQueryResult().count());
                  }
              });
              Iterator<Page<Item, QueryOutcome>> pages = items.pages().iterator();
              Page<Item, QueryOutcome> first = pages.next();
              out.add(first.size());
              out.add(first.getLowLevelResult().getItems().get(0).getString("PK"));
              out.add(first.hasNextPage());
              IteratorSupport<Item, QueryOutcome> all = items.iterator();
              List<String> ids = new ArrayList<>();
              while (all.hasNext()) {
                  ids.add(all.next().getString("PK"));
              }
              out.add(ids);
              out.add(seen);
              out.add(items.getAccumulatedItemCount());
              out.add(items.getAccumulatedScannedCount());

              // a result limit below the page size asks for no more than it
              ItemCollection<ScanOutcome> limited = table.scan(new ScanSpec().withMaxResultSize(1).withMaxPageSize(10)
                  .withExclusiveStartKey((KeyAttribute[]) null));
              List<String> limitedIds = new ArrayList<>();
              for (Item item : limited) {
                  limitedIds.add(item.getString("PK"));
              }
              out.add(limitedIds);

              // an update built with the expression builder
              table.updateItem(new UpdateItemSpec()
                  .withPrimaryKey(new PrimaryKey("PK", "p1", "SK", "s1"))
                  .withReturnConsumedCapacity(ReturnConsumedCapacity.TOTAL)
                  .withExpressionSpec(new ExpressionSpecBuilder()
                      .addUpdate(S("status").set("PENDING_DELETE"))
                      .addUpdate(NS("scores").append(1, 2))
                      .withCondition(attribute_exists("PK").and(S("status").ne("PENDING_DELETE")))
                      .buildForUpdate()));

              // a batch get, then its unprocessed keys
              BatchGetItemOutcome got = new DynamoDB(client).batchGetItem(ReturnConsumedCapacity.TOTAL,
                  new TableKeysAndAttributes("Person").withConsistentRead(true)
                      .addHashAndRangePrimaryKey("PK", "p1", "SK", "s1")
                      .addHashAndRangePrimaryKey("PK", "p2", "SK", "s2"));
              out.add(got.getTableItems().get("Person").size());
              out.add(got.getUnprocessedKeys().keySet());
              out.add(new DynamoDB(client).batchGetItemUnprocessed(got.getUnprocessedKeys()).getUnprocessedKeys().isEmpty());

              // a batch write, then its unprocessed items
              BatchWriteItemOutcome written = new DynamoDB(client).batchWriteItem(new BatchWriteItemSpec()
                  .withTableWriteItems(new TableWriteItems("Person")
                      .withItemsToPut(new Item().withPrimaryKey("PK", "p3", "SK", "s3").withString("status", "ACTIVE"))
                      .addHashAndRangePrimaryKeyToDelete("PK", "p4", "SK", "s4")));
              out.add(written.getUnprocessedItems().isEmpty());
              return out;
          }
      }
      """;

    @Test
    void documentApiSendsWhatV1Sent() throws Exception {
        List<Object> requests = new ArrayList<>();
        DynamoDbClient client = fakeClient(requests);
        List<Object> out = runFunction(DOCUMENT_DRIVER, client);

        // the first page of the index query, then the second through the item iterator
        assertThat(out.get(0)).isEqualTo(2);
        assertThat(out.get(1)).isEqualTo("p1");
        assertThat(out.get(2)).isEqualTo(true);
        assertThat(out.get(3)).isEqualTo(List.of("p1", "p2", "p3"));
        assertThat(out.get(4)).isEqualTo(List.of(2, 2, 1));
        assertThat(out.get(5)).isEqualTo(5);
        assertThat(out.get(6)).isEqualTo(10);
        QueryRequest query = (QueryRequest) requests.get(0);
        assertThat(query.tableName()).isEqualTo("Person");
        assertThat(query.indexName()).isEqualTo("gsi");
        // v2 takes no legacy key condition beside expressions, so the hash key joins the key condition expression
        assertThat(query.keyConditionExpression()).isEqualTo("#v1HashKey = :v1HashKey");
        assertThat(query.filterExpression()).isEqualTo("#0 = :0");
        assertThat(query.projectionExpression()).isEqualTo("#1");
        assertThat(query.expressionAttributeNames()).containsEntry("#0", "SK").containsEntry("#1", "PK")
          .containsEntry("#v1HashKey", "namespacedId");
        assertThat(query.expressionAttributeValues()).containsEntry(":0", AttributeValue.fromS("Namespace#a"))
          .containsEntry(":v1HashKey", AttributeValue.fromS("n1"));
        assertThat(query.hasKeyConditions()).isFalse();

        // the scan with a result limit of one asked for one item, and stopped there
        assertThat(out.get(7)).isEqualTo(List.of("p1"));
        ScanRequest scan = requests.stream().filter(ScanRequest.class::isInstance)
          .map(ScanRequest.class::cast).findFirst().orElseThrow();
        assertThat(scan.limit()).isEqualTo(1);
        // a null start key, as callers pass when there is none, sends none
        assertThat(scan.hasExclusiveStartKey()).isFalse();
        assertThat(requests.stream().filter(ScanRequest.class::isInstance)).hasSize(1);

        UpdateItemRequest update = requests.stream().filter(UpdateItemRequest.class::isInstance)
          .map(UpdateItemRequest.class::cast).findFirst().orElseThrow();
        assertThat(update.key()).containsEntry("PK", AttributeValue.fromS("p1")).containsEntry("SK", AttributeValue.fromS("s1"));
        assertThat(update.updateExpression()).isEqualTo("SET #0 = :0 ADD #1 :1");
        // the builder substitutes an equal value once
        assertThat(update.conditionExpression()).isEqualTo("attribute_exists(#2) AND #0 <> :0");
        assertThat(update.expressionAttributeValues().get(":1").ns()).containsExactlyInAnyOrder("1", "2");
        assertThat(update.returnConsumedCapacity()).isEqualTo(ReturnConsumedCapacity.TOTAL);

        BatchGetItemRequest batchGet = requests.stream().filter(BatchGetItemRequest.class::isInstance)
          .map(BatchGetItemRequest.class::cast).findFirst().orElseThrow();
        assertThat(batchGet.returnConsumedCapacity()).isEqualTo(ReturnConsumedCapacity.TOTAL);
        assertThat(batchGet.requestItems().get("Person").keys()).hasSize(2);
        assertThat(batchGet.requestItems().get("Person").consistentRead()).isTrue();
        assertThat(out.get(8)).isEqualTo(1);
        assertThat(out.get(9)).isEqualTo(Set.of("Person"));
        assertThat(out.get(10)).isEqualTo(true);

        BatchWriteItemRequest batchWrite = requests.stream().filter(BatchWriteItemRequest.class::isInstance)
          .map(BatchWriteItemRequest.class::cast).findFirst().orElseThrow();
        assertThat(batchWrite.requestItems().get("Person")).hasSize(2);
        assertThat(batchWrite.requestItems().get("Person").get(0).putRequest().item())
          .containsEntry("status", AttributeValue.fromS("ACTIVE"));
        assertThat(batchWrite.requestItems().get("Person").get(1).deleteRequest().key())
          .containsEntry("PK", AttributeValue.fromS("p4"));
        assertThat(out.get(11)).isEqualTo(true);
    }

    private static Map<String, AttributeValue> item(String pk) {
        return Map.of("PK", AttributeValue.fromS(pk));
    }

    /**
     * Answers queries with pages of two, two and one items, scans with as many items as asked for out of three, and batch
     * gets with one item and the second key unprocessed the first time.
     */
    private static DynamoDbClient fakeClient(List<Object> requests) {
        int[] batchGets = {0};
        return (DynamoDbClient) Proxy.newProxyInstance(DynamoDbDocumentApiShimTest.class.getClassLoader(),
          new Class<?>[]{DynamoDbClient.class}, (proxy, method, args) -> {
              Object request = args == null || args.length == 0 ? null : args[0];
              requests.add(request);
              switch (method.getName()) {
                  case "query": {
                      QueryRequest q = (QueryRequest) request;
                      String start = q.hasExclusiveStartKey() ? q.exclusiveStartKey().get("PK").s() : "";
                      if (start.isEmpty()) {
                          return QueryResponse.builder().items(item("p1"), item("p2")).count(2).scannedCount(4)
                            .lastEvaluatedKey(item("p2")).build();
                      }
                      return QueryResponse.builder().items(item("p3")).count(1).scannedCount(2).build();
                  }
                  case "scan": {
                      ScanRequest s = (ScanRequest) request;
                      List<Map<String, AttributeValue>> all = List.of(item("p1"), item("p2"), item("p3"));
                      int n = s.limit() == null ? all.size() : Math.min(s.limit(), all.size());
                      return ScanResponse.builder().items(all.subList(0, n)).count(n).scannedCount(n)
                        .lastEvaluatedKey(n < all.size() ? all.get(n - 1) : null).build();
                  }
                  case "updateItem":
                      return UpdateItemResponse.builder().build();
                  case "batchGetItem": {
                      BatchGetItemRequest b = (BatchGetItemRequest) request;
                      if (batchGets[0]++ == 0) {
                          KeysAndAttributes rest = b.requestItems().get("Person").toBuilder()
                            .keys(b.requestItems().get("Person").keys().get(1)).build();
                          return BatchGetItemResponse.builder().responses(Map.of("Person", List.of(item("p1"))))
                            .unprocessedKeys(Map.of("Person", rest)).build();
                      }
                      return BatchGetItemResponse.builder().responses(Map.of("Person", List.of(item("p2")))).build();
                  }
                  case "batchWriteItem":
                      return BatchWriteItemResponse.builder().build();
                  case "serviceName":
                      return "dynamodb";
                  case "close":
                      return null;
                  default:
                      throw new UnsupportedOperationException(method.getName());
              }
          });
    }

    private List<Object> run(String driver, String driverClass, boolean withShim) throws Exception {
        try (URLClassLoader loader = compile(driver, withShim)) {
            @SuppressWarnings("unchecked")
            Supplier<List<Object>> supplier = (Supplier<List<Object>>) loader.loadClass(driverClass).getDeclaredConstructor().newInstance();
            return supplier.get();
        }
    }

    private List<Object> runFunction(String driver, DynamoDbClient client) throws Exception {
        try (URLClassLoader loader = compile(driver, true)) {
            @SuppressWarnings("unchecked")
            Function<DynamoDbClient, List<Object>> function = (Function<DynamoDbClient, List<Object>>)
              loader.loadClass("com.acme.DocumentDriver").getDeclaredConstructor().newInstance();
            return function.apply(client);
        }
    }

    private URLClassLoader compile(String driver, boolean withShim) throws IOException {
        Path src = Files.createTempDirectory(tmp, "src");
        Path out = Files.createTempDirectory(tmp, "out");
        List<Path> files = new ArrayList<>();
        Path pkg = Files.createDirectories(src.resolve("com/acme"));
        if (withShim) {
            files.add(Files.writeString(pkg.resolve("DynamoDbDocumentApi.java"), MigrateDynamoDbDocumentApi.source("com.acme")));
        }
        String name = driver.substring(driver.indexOf("public class ") + 13).split("\\s")[0];
        files.add(Files.writeString(pkg.resolve(name + ".java"), driver));

        JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
        DiagnosticCollector<JavaFileObject> diagnostics = new DiagnosticCollector<>();
        try (StandardJavaFileManager fm = compiler.getStandardFileManager(diagnostics, null, StandardCharsets.UTF_8)) {
            boolean ok = compiler.getTask(null, fm, diagnostics,
              List.of("-d", out.toString(), "-classpath", System.getProperty("java.class.path"), "-Xlint:none", "-nowarn"),
              null, fm.getJavaFileObjectsFromPaths(files)).call();
            assertThat(ok).as(diagnostics.getDiagnostics().toString()).isTrue();
        }
        return new URLClassLoader(new URL[]{out.toUri().toURL()}, getClass().getClassLoader());
    }
}
