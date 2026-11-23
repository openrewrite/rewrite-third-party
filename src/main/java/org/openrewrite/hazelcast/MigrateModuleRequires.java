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

import lombok.Getter;
import org.openrewrite.ExecutionContext;
import org.openrewrite.Recipe;
import org.openrewrite.TreeVisitor;
import org.openrewrite.text.PlainText;
import org.openrewrite.text.PlainTextVisitor;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class MigrateModuleRequires extends Recipe {

    private static final String MODULE = "com.hazelcast.core";

    /**
     * A {@code requires} of the module that a Hazelcast 3 jar was, with the line break that ends it. Jars before 3.12
     * named no module, so the module path called them after the jar, as {@code hazelcast}, {@code hazelcast.client}
     * or {@code hazelcast.all}.
     */
    private static final Pattern REQUIRES = Pattern.compile(
            "(?m)^([ \\t]*requires(?:\\s+(?:transitive|static))*\\s+)" +
            "(hazelcast|hazelcast\\.client|hazelcast\\.all|com\\.hazelcast\\.client|com\\.hazelcast\\.core)" +
            "(\\s*;[ \\t]*(?:\\r?\\n)?)");

    @Getter
    final String displayName = "Require the Hazelcast 5 module";

    @Getter
    final String description = "Hazelcast 5 is the module `com.hazelcast.core`, which also holds the client. This changes a " +
            "`module-info.java` that required Hazelcast 3 as `hazelcast`, `hazelcast.client`, `hazelcast.all` or " +
            "`com.hazelcast.client` to require `com.hazelcast.core` once.";

    @Override
    public TreeVisitor<?, ExecutionContext> getVisitor() {
        return new PlainTextVisitor<ExecutionContext>() {
            @Override
            public PlainText visitText(PlainText text, ExecutionContext ctx) {
                if (!"module-info.java".equals(text.getSourcePath().getFileName().toString())) {
                    return text;
                }
                Matcher matcher = REQUIRES.matcher(text.getText());
                StringBuffer migrated = new StringBuffer();
                boolean required = false;
                while (matcher.find()) {
                    String replacement = required ? "" : matcher.group(1) + MODULE + matcher.group(3);
                    matcher.appendReplacement(migrated, Matcher.quoteReplacement(replacement));
                    required = true;
                }
                matcher.appendTail(migrated);
                return migrated.toString().equals(text.getText()) ? text : text.withText(migrated.toString());
            }
        };
    }
}
