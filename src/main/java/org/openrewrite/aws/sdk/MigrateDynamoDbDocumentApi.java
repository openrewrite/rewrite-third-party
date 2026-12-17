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

import lombok.EqualsAndHashCode;
import lombok.Value;
import org.jspecify.annotations.Nullable;
import org.openrewrite.*;
import org.openrewrite.internal.StringUtils;
import org.openrewrite.java.ChangeType;
import org.openrewrite.java.JavaIsoVisitor;
import org.openrewrite.java.JavaParser;
import org.openrewrite.java.tree.J;
import org.openrewrite.java.tree.JavaType;
import org.openrewrite.java.tree.TypeUtils;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.*;

import static java.util.Collections.emptyList;

/**
 * v2 has no Document API, and v2-migration moves its types to a package that does not exist. The Enhanced client's
 * documents differ in shape, so the calls go to a generated class with v1's API on the v2 client instead.
 */
@Value
@EqualsAndHashCode(callSuper = false)
public class MigrateDynamoDbDocumentApi extends ScanningRecipe<ProjectShims> {

    @Option(displayName = "Generate helpers",
            description = AwsMigrationScope.GENERATE_HELPERS,
            required = false)
    @Nullable
    Boolean generateHelpers;

    static final String SHIM = "DynamoDbDocumentApi";
    private static final String DOCUMENT = "com.amazonaws.services.dynamodbv2.document.";
    private static final String XSPEC = "com.amazonaws.services.dynamodbv2.xspec.";

    // the v1 types the generated class has, by simple name
    private static final Map<String, String> TYPES = new LinkedHashMap<>();

    static {
        for (String type : Arrays.asList("DynamoDB", "Table", "Index", "Item", "PrimaryKey", "KeyAttribute", "ItemCollection",
                "TableCollection", "QueryOutcome", "ScanOutcome", "GetItemOutcome", "PutItemOutcome", "UpdateItemOutcome",
                "DeleteItemOutcome", "DeleteTableOutcome", "TableWriteItems", "BatchWriteItemOutcome", "ItemUtils",
                "IncompatibleTypeException", "Expected", "RangeKeyCondition", "KeyConditions", "AttributeUpdate", "QueryFilter",
                "ScanFilter", "Page", "LowLevelResultListener", "TableKeysAndAttributes", "BatchGetItemOutcome")) {
            TYPES.put(type, DOCUMENT + type);
        }
        for (String type : Arrays.asList("GetItemSpec", "PutItemSpec", "DeleteItemSpec", "UpdateItemSpec", "QuerySpec", "ScanSpec",
                "BatchGetItemSpec", "BatchWriteItemSpec")) {
            TYPES.put(type, DOCUMENT + "spec." + type);
        }
        for (String type : Arrays.asList("ValueMap", "NameMap")) {
            TYPES.put(type, DOCUMENT + "utils." + type);
        }
        TYPES.put("Filter", DOCUMENT + "internal.Filter");
        TYPES.put("IteratorSupport", DOCUMENT + "internal.IteratorSupport");
        for (String type : Arrays.asList("ExpressionSpecBuilder", "AddAction", "AndCondition", "B", "BOOL", "BS", "BetweenCondition",
                "ComparatorCondition", "Condition", "DeleteAction", "DeleteItemExpressionSpec", "FunctionCondition",
                "FunctionOperand", "GetItemExpressionSpec", "IfNotExistsFunction", "InCondition", "L",
                "ListAppendFunction", "M", "MinusOperation", "N", "NS", "NULL", "NegationCondition", "Operand",
                "OrCondition", "ParenthesizedCondition", "PathOperand", "PlusOperation", "PutItemExpressionSpec",
                "QueryExpressionSpec", "RemoveAction", "S", "SS", "ScanExpressionSpec", "SetAction", "UpdateAction",
                "UpdateItemExpressionSpec")) {
            TYPES.put(type, XSPEC + type);
        }
    }

    String displayName = "Migrate the AWS SDK v1 DynamoDB Document API";

    String description = "Runs before `software.amazon.awssdk.v2migration.AwsSdkJavaV1ToV2`. Moves the v1 Document API " +
                         "(`DynamoDB`, `Table`, `Item`, `PrimaryKey`, the item specs and outcomes, `ItemCollection`, `ValueMap`, " +
                         "`NameMap`, `TableWriteItems`, `TableKeysAndAttributes`, the batch specs and outcomes, `ItemUtils`, the legacy " +
                         "`Expected`, `RangeKeyCondition`, `AttributeUpdate`, `QueryFilter` and `ScanFilter` conditions, `Item`'s JSON " +
                         "conversions, paging through `Page`, `IteratorSupport` and `LowLevelResultListener`, and the `xspec` expression " +
                         "builder) to a generated `DynamoDbDocumentApi` with the same API and item values on the v2 `DynamoDbClient`, " +
                         "which still takes the legacy conditions.";

    @Override
    public ProjectShims getInitialValue(ExecutionContext ctx) {
        return new ProjectShims();
    }

    @Override
    public TreeVisitor<?, ExecutionContext> getScanner(ProjectShims acc) {
        return new TreeVisitor<Tree, ExecutionContext>() {
            @Override
            public @Nullable Tree visit(@Nullable Tree tree, ExecutionContext ctx) {
                if (tree instanceof SourceFile) {
                    acc.recordExisting((SourceFile) tree);
                }
                if (tree instanceof J.CompilationUnit && usesDocumentApi((J.CompilationUnit) tree)) {
                    acc.require((J.CompilationUnit) tree);
                }
                return tree;
            }
        };
    }

    @Override
    public Collection<? extends SourceFile> generate(ProjectShims acc, ExecutionContext ctx) {
        if (Boolean.FALSE.equals(generateHelpers)) {
            return emptyList();
        }
        return acc.generate(SHIM, MigrateDynamoDbDocumentApi::source,
                JavaParser.fromJavaVersion().classpathFromResources(ctx, "dynamodb-2", "aws-core-2", "sdk-core-2", "utils-2"), ctx);
    }

    @Override
    public TreeVisitor<?, ExecutionContext> getVisitor(ProjectShims acc) {
        return JavaOnly.check(new TreeVisitor<Tree, ExecutionContext>() {
            @Override
            public @Nullable Tree visit(@Nullable Tree tree, ExecutionContext ctx) {
                return tree instanceof J.CompilationUnit && usesDocumentApi((J.CompilationUnit) tree) ?
                        org.openrewrite.marker.SearchResult.found(tree) : tree;
            }
        }, new JavaIsoVisitor<ExecutionContext>() {
            @Override
            public J.CompilationUnit visitCompilationUnit(J.CompilationUnit cu, ExecutionContext ctx) {
                String shim = acc.fqn(cu, SHIM);
                if (shim == null) {
                    return cu;
                }
                // xspec's builder has methods named for the operand types they return, as `S("name")` returns an `S`.
                // ChangeType takes a statically imported one for a reference to the type, so they go by another name while
                // the types change
                J.CompilationUnit c = (J.CompilationUnit) new JavaIsoVisitor<ExecutionContext>() {
                    @Override
                    public J.MethodInvocation visitMethodInvocation(J.MethodInvocation method, ExecutionContext ctx) {
                        J.MethodInvocation m = super.visitMethodInvocation(method, ctx);
                        return isOperandFactory(m) ? m.withName(m.getName().withSimpleName(m.getSimpleName() + OPERAND_FACTORY)) : m;
                    }
                }.visitNonNull(cu, ctx);
                for (Map.Entry<String, String> type : TYPES.entrySet()) {
                    doAfterVisit(new ChangeType(type.getValue(), shim + "$" + type.getKey(), true).getVisitor());
                }
                doAfterVisit(new JavaIsoVisitor<ExecutionContext>() {
                    @Override
                    public J.MethodInvocation visitMethodInvocation(J.MethodInvocation method, ExecutionContext ctx) {
                        J.MethodInvocation m = super.visitMethodInvocation(method, ctx);
                        String name = m.getSimpleName();
                        return name.endsWith(OPERAND_FACTORY) ?
                                m.withName(m.getName().withSimpleName(name.substring(0, name.length() - OPERAND_FACTORY.length()))) : m;
                    }
                });
                return c;
            }
        });
    }

    private static final String OPERAND_FACTORY = "$xspecOperand";

    private static boolean isOperandFactory(J.MethodInvocation m) {
        JavaType.Method type = m.getMethodType();
        JavaType.FullyQualified returned = type == null ? null : TypeUtils.asFullyQualified(type.getReturnType());
        return returned != null && m.getSelect() == null &&
               type.getDeclaringType().getFullyQualifiedName().equals(XSPEC + "ExpressionSpecBuilder") &&
               returned.getClassName().equals(m.getSimpleName());
    }

    private static boolean usesDocumentApi(J.CompilationUnit cu) {
        for (JavaType type : cu.getTypesInUse().getTypesInUse()) {
            if (type instanceof JavaType.FullyQualified && TYPES.containsValue(((JavaType.FullyQualified) type).getFullyQualifiedName())) {
                return true;
            }
        }
        return false;
    }

    static String source(String pkg) {
        try (InputStream in = MigrateDynamoDbDocumentApi.class.getResourceAsStream("/META-INF/rewrite/aws-sdk/" + SHIM + ".java.template")) {
            return StringUtils.readFully(Objects.requireNonNull(in), StandardCharsets.UTF_8)
                    .replace("__PACKAGE__", ProjectShims.packageLine(pkg));
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }
}
