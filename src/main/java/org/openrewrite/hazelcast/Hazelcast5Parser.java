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

import org.openrewrite.ExecutionContext;
import org.openrewrite.java.JavaParser;

final class Hazelcast5Parser {

    private Hazelcast5Parser() {
    }

    /**
     * Parser for templates that produce Hazelcast 5 code, so that what they insert is typed with the Hazelcast 5 API
     * rather than with the Hazelcast 3 API the rest of the source file still resolves.
     */
    static JavaParser.Builder<?, ?> parser(ExecutionContext ctx) {
        return JavaParser.fromJavaVersion().classpathFromResources(ctx, "hazelcast-5");
    }
}
