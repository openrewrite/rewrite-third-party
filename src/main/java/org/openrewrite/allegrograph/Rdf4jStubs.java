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

/**
 * Just enough of RDF4J 5 for templates to produce typed code, as this module does not depend on RDF4J.
 */
final class Rdf4jStubs {

    private Rdf4jStubs() {
    }

    static final String[] SIMPLE_VALUE_FACTORY = {
            "package org.eclipse.rdf4j.model;\n" +
            "public interface ValueFactory {}",
            "package org.eclipse.rdf4j.model.impl;\n" +
            "public class SimpleValueFactory implements org.eclipse.rdf4j.model.ValueFactory {\n" +
            "    protected SimpleValueFactory() {}\n" +
            "    public static SimpleValueFactory getInstance() { return null; }\n" +
            "}"
    };
}
