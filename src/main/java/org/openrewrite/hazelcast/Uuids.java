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

import org.openrewrite.Tree;
import org.openrewrite.java.tree.*;
import org.openrewrite.marker.Markers;

import static java.util.Collections.emptyList;

final class Uuids {

    static final String UUID = "java.util.UUID";

    private Uuids() {
    }

    static JavaType.FullyQualified type() {
        return JavaType.ShallowClass.build(UUID);
    }

    static J.Identifier identifier(Space prefix) {
        return new J.Identifier(Tree.randomId(), prefix, Markers.EMPTY, emptyList(), "UUID", type(), null);
    }

    /**
     * The declaration with {@code UUID} in place of its type, for each of its variables too.
     */
    static J.VariableDeclarations declaredAsUuid(J.VariableDeclarations declarations) {
        TypeTree typeExpression = declarations.getTypeExpression();
        if (typeExpression == null) {
            return declarations;
        }
        JavaType.FullyQualified uuid = type();
        return declarations
                .withTypeExpression(identifier(typeExpression.getPrefix()))
                .withVariables(org.openrewrite.internal.ListUtils.map(declarations.getVariables(), v -> v
                        .withType(uuid)
                        .withVariableType(v.getVariableType() == null ? null : v.getVariableType().withType(uuid))
                        .withName(v.getName()
                                .withType(uuid)
                                .withFieldType(v.getName().getFieldType() == null ? null : v.getName().getFieldType().withType(uuid)))));
    }
}
