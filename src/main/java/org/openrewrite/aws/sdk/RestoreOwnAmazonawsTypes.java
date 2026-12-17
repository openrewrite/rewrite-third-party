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
import org.openrewrite.java.tree.TypeUtils;
import software.amazon.awssdk.v2migration.internal.utils.NamingConversionUtils;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;

/**
 * AWS's {@code ChangeSdkType} renames every type in a {@code com.amazonaws.services} package by its name alone, so it also
 * renames the classes a repository declares there itself, as the DynamoDB Streams Kinesis Adapter does, and the references
 * to them. It renames a class declaration but not its constructors, which then no longer compile.
 */
public class RestoreOwnAmazonawsTypes extends ScanningRecipe<RestoreOwnAmazonawsTypes.Accumulator> {

    @Getter
    final String displayName = "Restore the repository's own types in `com.amazonaws` packages";

    @Getter
    final String description = "Runs after `software.amazon.awssdk.v2migration.AwsSdkJavaV1ToV2`, which renames the types a " +
            "repository declares in `com.amazonaws.services` packages as if they were SDK v1 types, in a file that also uses SDK v1. " +
            "Gives those types and the references to them their names back. That includes types generated into the repository's own " +
            "`com.amazonaws` packages in the same run, such as a DynamoDB Local helper beside the tests that used it.";

    public static class Accumulator {
        final Set<String> declared = ConcurrentHashMap.newKeySet();
        final Set<String> used = ConcurrentHashMap.newKeySet();
    }

    @Override
    public Accumulator getInitialValue(ExecutionContext ctx) {
        return new Accumulator();
    }

    @Override
    public TreeVisitor<?, ExecutionContext> getScanner(Accumulator acc) {
        return new TreeVisitor<Tree, ExecutionContext>() {
            @Override
            public @Nullable Tree visit(@Nullable Tree tree, ExecutionContext ctx) {
                if (tree instanceof J.CompilationUnit) {
                    J.CompilationUnit cu = (J.CompilationUnit) tree;
                    acc.declared.addAll(FindAwsSdkV1MigrationTargets.declaredAmazonawsTypes(cu));
                    for (JavaType type : cu.getTypesInUse().getTypesInUse()) {
                        JavaType.FullyQualified fq = TypeUtils.asFullyQualified(type);
                        if (fq != null && fq.getFullyQualifiedName().startsWith("com.amazonaws.")) {
                            acc.used.add(fq.getFullyQualifiedName());
                        }
                    }
                }
                return tree;
            }
        };
    }

    @Override
    public TreeVisitor<?, ExecutionContext> getVisitor(Accumulator acc) {
        Map<String, String> renamed = renamed(acc.declared);
        Map<String, String> ownPackages = ownPackages(acc);
        if (renamed.isEmpty() && ownPackages.isEmpty()) {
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
                Map<String, String> changes = new TreeMap<>(renamed);
                changes.putAll(generatedInOwnPackages((J.CompilationUnit) tree, ownPackages, renamed));
                for (Map.Entry<String, String> e : changes.entrySet()) {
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
            if (original == null || simpleName(original).equals(cd.getSimpleName()) &&
                                    (cd.getType() == null || original.equals(cd.getType().getFullyQualifiedName()))) {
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

    /**
     * The packages under {@code com.amazonaws.services} that only the repository declares types in, as no type the
     * repository uses there comes from elsewhere, keyed by the package AWS's type change moves their types to.
     */
    private static Map<String, String> ownPackages(Accumulator acc) {
        Set<String> foreign = new HashSet<>();
        for (String used : acc.used) {
            if (!acc.declared.contains(used)) {
                foreign.add(packageOf(used.split("\\$")[0]));
            }
        }
        Map<String, String> own = new HashMap<>();
        for (String declared : acc.declared) {
            String pkg = packageOf(declared.split("\\$")[0]);
            if (!pkg.startsWith("com.amazonaws.services.") || foreign.contains(pkg)) {
                continue;
            }
            String v2 = v2Equivalent(pkg + "." + PROBE);
            if (v2 != null && v2.endsWith("." + PROBE) && !packageOf(v2).equals(pkg)) {
                own.put(packageOf(v2), pkg);
            }
        }
        return own;
    }

    /**
     * Types a recipe earlier in the run generated into one of the repository's own packages, which the scan could not see,
     * and which AWS's type change moved to its v2 package under the same name.
     */
    private static Map<String, String> generatedInOwnPackages(J.CompilationUnit cu, Map<String, String> ownPackages,
                                                              Map<String, String> renamed) {
        Map<String, String> generated = new TreeMap<>();
        if (ownPackages.isEmpty()) {
            return generated;
        }
        for (JavaType type : cu.getTypesInUse().getTypesInUse()) {
            JavaType.FullyQualified fq = TypeUtils.asFullyQualified(type);
            if (fq == null) {
                continue;
            }
            String fqn = fq.getFullyQualifiedName().split("\\$")[0];
            String own = ownPackages.get(packageOf(fqn));
            if (own != null && !renamed.containsKey(fqn)) {
                String original = own + "." + simpleName(fqn);
                if (fqn.equals(v2Equivalent(original))) {
                    generated.put(fqn, original);
                }
            }
        }
        return generated;
    }

    private static @Nullable String v2Equivalent(String fqn) {
        try {
            return NamingConversionUtils.getV2Equivalent(fqn);
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static String packageOf(String fqn) {
        return fqn.substring(0, Math.max(0, fqn.lastIndexOf('.')));
    }

    private static final String PROBE = "OwnTypeProbe";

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
