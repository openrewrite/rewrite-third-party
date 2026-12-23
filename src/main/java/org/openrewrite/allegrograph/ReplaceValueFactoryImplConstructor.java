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

    private static final String VALUE_FACTORY_IMPL = "org.eclipse.rdf4j.model.impl.ValueFactoryImpl";
    private static final MethodMatcher CONSTRUCTOR = new MethodMatcher(VALUE_FACTORY_IMPL + " <constructor>()");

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
                // An anonymous subclass keeps its constructor; SimpleValueFactory's protected one is reachable from it
                if (!CONSTRUCTOR.matches(newClass) || newClass.getBody() != null) {
                    return super.visitNewClass(newClass, ctx);
                }
                maybeRemoveImport(VALUE_FACTORY_IMPL);
                maybeAddImport(SIMPLE_VALUE_FACTORY);
                return JavaTemplate.builder("SimpleValueFactory.getInstance()")
                       .imports(SIMPLE_VALUE_FACTORY)
                       .javaParser(JavaParser.fromJavaVersion().dependsOn(
                              "package org.eclipse.rdf4j.model;\n" +
                                     "public interface ValueFactory {}",
                              "package org.eclipse.rdf4j.model.impl;\n" +
                                     "public class SimpleValueFactory implements org.eclipse.rdf4j.model.ValueFactory {\n" +
                                     "    protected SimpleValueFactory() {}\n" +
                                     "    public static SimpleValueFactory getInstance() { return null; }\n" +
                                     "}"))
                       .build()
                       .apply(getCursor(), newClass.getCoordinates().replace());
            }
        });
    }
}
