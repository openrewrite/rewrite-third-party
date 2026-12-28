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

import org.openrewrite.ExecutionContext;
import org.openrewrite.java.JavaParser;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

final class AwsV2Parser {

    private AwsV2Parser() {
    }

    /**
     * Parser for templates that produce AWS SDK v2 code, so the result is fully typed before v2-migration runs.
     */
    static JavaParser.Builder<?, ?> parser(ExecutionContext ctx, String... additionalArtifacts) {
        List<String> artifacts = new ArrayList<>(Arrays.asList(
                "auth-2", "identity-spi-2", "regions-2", "sdk-core-2", "utils-2", "iam-policy-builder-2"));
        artifacts.addAll(Arrays.asList(additionalArtifacts));
        return JavaParser.fromJavaVersion().classpathFromResources(ctx, artifacts.toArray(new String[0]));
    }
}
