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
package org.openrewrite.allegrograph;

import lombok.Getter;
import org.openrewrite.ExecutionContext;
import org.openrewrite.Preconditions;
import org.openrewrite.Recipe;
import org.openrewrite.TreeVisitor;
import org.openrewrite.java.JavaIsoVisitor;
import org.openrewrite.java.search.UsesType;
import org.openrewrite.java.tree.J;
import org.openrewrite.java.tree.JavaType;
import org.openrewrite.java.tree.TypeUtils;

import java.util.Arrays;
import java.util.List;

import static java.util.Collections.singletonList;

public class RemoveIterationExceptionTypeParameter extends Recipe {

    private static final List<String> ITERATIONS = Arrays.asList(
            "org.eclipse.rdf4j.common.iteration.Iteration",
            "org.eclipse.rdf4j.common.iteration.CloseableIteration");

    @Getter
    final String displayName = "Remove the exception type argument of RDF4J iterations";

    @Getter
    final String description = "RDF4J 5 dropped the exception type parameter of `CloseableIteration`, so " +
            "`CloseableIteration<Statement, RepositoryException>` becomes `CloseableIteration<Statement>`. " +
            "`Iteration<T, X>` is treated the same way, ahead of becoming `CloseableIteration<T>`.";

    @Override
    public TreeVisitor<?, ExecutionContext> getVisitor() {
        return Preconditions.check(
                Preconditions.or(new UsesType<>(ITERATIONS.get(0), false), new UsesType<>(ITERATIONS.get(1), false)),
                new JavaIsoVisitor<ExecutionContext>() {
                    @Override
                    public J.ParameterizedType visitParameterizedType(J.ParameterizedType type, ExecutionContext ctx) {
                        J.ParameterizedType pt = super.visitParameterizedType(type, ctx);
                        if (pt.getTypeParameters() == null || pt.getTypeParameters().size() != 2 || !isIteration(pt.getClazz().getType())) {
                            return pt;
                        }
                        JavaType.FullyQualified dropped = TypeUtils.asFullyQualified(pt.getTypeParameters().get(1).getType());
                        if (dropped != null) {
                            maybeRemoveImport(dropped.getFullyQualifiedName());
                        }
                        pt = pt.withTypeParameters(singletonList(pt.getTypeParameters().get(0)));
                        JavaType.Parameterized attributed = TypeUtils.asParameterized(pt.getType());
                        if (attributed != null && attributed.getTypeParameters().size() == 2) {
                            pt = pt.withType(attributed.withTypeParameters(singletonList(attributed.getTypeParameters().get(0))));
                        }
                        return pt;
                    }
                });
    }

    private static boolean isIteration(JavaType type) {
        for (String iteration : ITERATIONS) {
            if (TypeUtils.isOfClassType(type, iteration)) {
                return true;
            }
        }
        return false;
    }
}
