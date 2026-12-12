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

import lombok.Getter;
import org.jspecify.annotations.Nullable;
import org.openrewrite.ExecutionContext;
import org.openrewrite.ScanningRecipe;
import org.openrewrite.Tree;
import org.openrewrite.TreeVisitor;
import org.openrewrite.aws.sdk.search.FindAwsSdkV1MigrationTargets;
import org.openrewrite.java.ChangeType;
import org.openrewrite.java.search.UsesType;
import org.openrewrite.internal.ListUtils;
import org.openrewrite.java.tree.J;
import org.openrewrite.java.tree.JavaType;
import software.amazon.awssdk.v2migration.internal.utils.NamingConversionUtils;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;

/**
 * AWS's {@code ChangeSdkType} renames every type in a {@code com.amazonaws.services} package by its name alone, so it also
 * renames the classes a repository declares there itself, as the DynamoDB Streams Kinesis Adapter does, and the references
 * to them. It renames a class declaration but not its constructors, which then no longer compile.
 */
public class RestoreOwnAmazonawsTypes extends ScanningRecipe<Set<String>> {

    @Getter
    final String displayName = "Restore the repository's own types in `com.amazonaws` packages";

    @Getter
    final String description = "Runs after `software.amazon.awssdk.v2migration.AwsSdkJavaV1ToV2`, which renames the types a " +
            "repository declares in `com.amazonaws.services` packages as if they were SDK v1 types, in a file that also uses SDK v1. " +
            "Gives those types and the references to them their names back.";

    @Override
    public Set<String> getInitialValue(ExecutionContext ctx) {
        return ConcurrentHashMap.newKeySet();
    }

    @Override
    public TreeVisitor<?, ExecutionContext> getScanner(Set<String> declared) {
        return new TreeVisitor<Tree, ExecutionContext>() {
            @Override
            public @Nullable Tree visit(@Nullable Tree tree, ExecutionContext ctx) {
                if (tree instanceof J.CompilationUnit) {
                    declared.addAll(FindAwsSdkV1MigrationTargets.declaredAmazonawsTypes((J.CompilationUnit) tree));
                }
                return tree;
            }
        };
    }

    @Override
    public TreeVisitor<?, ExecutionContext> getVisitor(Set<String> declared) {
        Map<String, String> renamed = renamed(declared);
        if (renamed.isEmpty()) {
            return TreeVisitor.noop();
        }
        // The package and name AWS's type change gives a top-level declaration, to its declared name
        Map<String, String> declarations = new HashMap<>();
        for (Map.Entry<String, String> e : renamed.entrySet()) {
            String original = e.getValue();
            if (original.indexOf('$') < 0) {
                declarations.put(packageOf(original) + "." + simpleName(e.getKey()), original);
            }
        }
        return new TreeVisitor<Tree, ExecutionContext>() {
            @Override
            public @Nullable Tree visit(@Nullable Tree tree, ExecutionContext ctx) {
                if (!(tree instanceof J.CompilationUnit)) {
                    return tree;
                }
                Tree t = restoreDeclarations((J.CompilationUnit) tree, declarations);
                for (Map.Entry<String, String> e : renamed.entrySet()) {
                    if (new UsesType<>(e.getKey(), true).visit(t, ctx) != t) {
                        t = new ChangeType(e.getKey(), e.getValue(), false).getVisitor().visit(t, ctx);
                    }
                }
                return t;
            }
        };
    }

    /**
     * AWS's type change renames a class declaration even where nothing in its file refers to the class by type.
     */
    private static J.CompilationUnit restoreDeclarations(J.CompilationUnit cu, Map<String, String> declarations) {
        String pkg = cu.getPackageDeclaration() == null ? "" : cu.getPackageDeclaration().getPackageName();
        return cu.withClasses(ListUtils.map(cu.getClasses(), cd -> {
            String original = declarations.get(pkg + "." + cd.getSimpleName());
            if (original == null) {
                return cd;
            }
            JavaType.FullyQualified type = cd.getType();
            if (type instanceof JavaType.Class) {
                type = ((JavaType.Class) type).withFullyQualifiedName(original);
            } else if (type != null) {
                type = JavaType.ShallowClass.build(original);
            }
            return cd.withName(cd.getName().withSimpleName(simpleName(original)).withType(type)).withType(type);
        }));
    }

    private static String packageOf(String fqn) {
        return fqn.substring(0, Math.max(0, fqn.lastIndexOf('.')));
    }

    private static String simpleName(String fqn) {
        return fqn.substring(fqn.lastIndexOf('.') + 1);
    }

    /**
     * The name AWS's type change gives each declared type, to the declared name. Nested types follow their outermost type.
     */
    static Map<String, String> renamed(Set<String> declared) {
        Map<String, String> renamed = new TreeMap<>();
        for (String fqn : declared) {
            int nested = fqn.indexOf('$');
            String outer = nested < 0 ? fqn : fqn.substring(0, nested);
            String v2;
            try {
                v2 = NamingConversionUtils.getV2Equivalent(outer);
            } catch (RuntimeException e) {
                continue;
            }
            if (v2 == null || v2.equals(outer) || declared.contains(v2)) {
                continue;
            }
            renamed.put(nested < 0 ? v2 : v2 + fqn.substring(nested), fqn);
        }
        return renamed;
    }
}
