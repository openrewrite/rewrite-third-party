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
package org.openrewrite.hazelcast.table;

import lombok.Value;
import org.openrewrite.Column;
import org.openrewrite.DataTable;
import org.openrewrite.Recipe;

public class LibrariesBuiltForHazelcast3 extends DataTable<LibrariesBuiltForHazelcast3.Row> {

    public LibrariesBuiltForHazelcast3(Recipe recipe) {
        super(recipe, "Libraries built for Hazelcast 3",
                "Libraries a module resolves that depend on Hazelcast 3 and that the migration doesn't upgrade. " +
                "A repository with one is left on Hazelcast 3 until the library is upgraded to a release built for " +
                "Hazelcast 4 or later.");
    }

    @Value
    public static class Row {
        @Column(displayName = "Source path",
                description = "The build file of the module that resolves the library.")
        String sourcePath;

        @Column(displayName = "Library",
                description = "The library, as `groupId:artifactId:version`.")
        String library;

        @Column(displayName = "Hazelcast version",
                description = "The Hazelcast version the library depends on.")
        String hazelcastVersion;
    }
}
