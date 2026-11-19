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
import org.openrewrite.java.JavaParser;
import org.openrewrite.java.JavaTemplate;
import org.openrewrite.java.JavaVisitor;
import org.openrewrite.java.MethodMatcher;
import org.openrewrite.java.search.UsesMethod;
import org.openrewrite.java.tree.J;

public class ReplaceValueFactoryImplConstructor extends Recipe {

    private static final MethodMatcher CONSTRUCTOR =
            new MethodMatcher("org.eclipse.rdf4j.model.impl.ValueFactoryImpl <constructor>()");

    private static final String SIMPLE_VALUE_FACTORY = "org.eclipse.rdf4j.model.impl.SimpleValueFactory";

    @Getter
    final String displayName = "Replace `new ValueFactoryImpl()` with `SimpleValueFactory.getInstance()`";

    @Getter
    final String description = "RDF4J 3 removed `ValueFactoryImpl`. Its replacement, `SimpleValueFactory`, has no public " +
            "constructor, so each `new ValueFactoryImpl()` becomes the shared `SimpleValueFactory.getInstance()`.";

    @Override
    public TreeVisitor<?, ExecutionContext> getVisitor() {
        return Preconditions.check(new UsesMethod<>(CONSTRUCTOR), new JavaVisitor<ExecutionContext>() {
            @Override
            public J visitNewClass(J.NewClass newClass, ExecutionContext ctx) {
                J j = super.visitNewClass(newClass, ctx);
                // An anonymous subclass keeps its constructor; SimpleValueFactory's protected one is reachable from it
                if (!(j instanceof J.NewClass)) {
                    return j;
                }
                J.NewClass nc = (J.NewClass) j;
                if (!CONSTRUCTOR.matches(nc) || nc.getBody() != null) {
                    return nc;
                }
                maybeRemoveImport("org.eclipse.rdf4j.model.impl.ValueFactoryImpl");
                maybeAddImport(SIMPLE_VALUE_FACTORY);
                return JavaTemplate.builder("SimpleValueFactory.getInstance()")
                        .imports(SIMPLE_VALUE_FACTORY)
                        .javaParser(JavaParser.fromJavaVersion().dependsOn(Rdf4jStubs.SIMPLE_VALUE_FACTORY))
                        .build()
                        .apply(getCursor(), nc.getCoordinates().replace());
            }
        });
    }
}
