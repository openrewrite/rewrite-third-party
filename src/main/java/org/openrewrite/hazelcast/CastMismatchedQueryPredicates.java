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
import org.jspecify.annotations.Nullable;
import org.openrewrite.ExecutionContext;
import org.openrewrite.Preconditions;
import org.openrewrite.Recipe;
import org.openrewrite.TreeVisitor;
import org.openrewrite.internal.ListUtils;
import org.openrewrite.java.JavaIsoVisitor;
import org.openrewrite.java.ShortenFullyQualifiedTypeReferences;
import org.openrewrite.java.search.UsesType;
import org.openrewrite.java.tree.*;
import org.openrewrite.marker.Markers;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static java.util.Collections.emptyList;
import static org.openrewrite.Tree.randomId;

public class CastMismatchedQueryPredicates extends Recipe {

    private static final String PREDICATE = "com.hazelcast.query.Predicate";

    private static final List<String> QUERYABLE = Arrays.asList(
            "com.hazelcast.core.IMap",
            "com.hazelcast.map.IMap",
            "com.hazelcast.core.ReplicatedMap",
            "com.hazelcast.replicatedmap.ReplicatedMap",
            "com.hazelcast.map.QueryCache");

    @Getter
    final String displayName = "Cast Hazelcast query predicates whose types differ from their map's";

    @Getter
    final String description = "Hazelcast 3 took a raw `Predicate` in the query methods of `IMap`, such as `values(Predicate)`, " +
            "`keySet(Predicate)` and `entrySet(Predicate)`, so a `Predicate<String, String>` queried an " +
            "`IMap<String, Token>`. Hazelcast 4.0 typed those parameters `Predicate<K, V>` after the map. Where the " +
            "predicate passed has other type arguments than the map, this casts it through the raw `Predicate`, which " +
            "is what Hazelcast 3 received, to the map's `Predicate<K, V>`, so that the query goes on compiling and " +
            "finding the same entries, and returns what it returned.";

    @Override
    public TreeVisitor<?, ExecutionContext> getVisitor() {
        return Preconditions.check(new UsesType<>("com.hazelcast..*", false), new JavaIsoVisitor<ExecutionContext>() {
            @Override
            public J.MethodInvocation visitMethodInvocation(J.MethodInvocation method, ExecutionContext ctx) {
                J.MethodInvocation m = super.visitMethodInvocation(method, ctx);
                JavaType.Method methodType = m.getMethodType();
                Expression select = m.getSelect();
                JavaType.Parameterized map = select == null ? null : TypeUtils.asParameterized(select.getType());
                if (methodType == null || map == null || !QUERYABLE.contains(map.getFullyQualifiedName()) ||
                    map.getTypeParameters().size() != 2) {
                    return m;
                }
                List<JavaType> parameters = methodType.getParameterTypes();
                return m.withArguments(ListUtils.map(m.getArguments(), (i, argument) -> {
                    if (i >= parameters.size() || !TypeUtils.isOfClassType(parameters.get(i), PREDICATE) ||
                        argument instanceof J.Lambda || argument instanceof J.MemberReference) {
                        return argument;
                    }
                    JavaType.Parameterized predicate = predicateType(argument.getType(), 0);
                    if (predicate == null || sameTypes(predicate.getTypeParameters(), map.getTypeParameters())) {
                        return argument;
                    }
                    return castToMapPredicate(argument, map);
                }));
            }

            /**
             * {@code (Predicate<K, V>) (Predicate) argument} for the {@code K} and {@code V} of the map. Passing the raw
             * {@code Predicate} alone would compile too, but would erase the generic type the call returns.
             */
            private Expression castToMapPredicate(Expression argument, JavaType.Parameterized map) {
                boolean qualified = importsOtherPredicate();
                if (!qualified) {
                    maybeAddImport(PREDICATE);
                }
                Expression operand = argument.withPrefix(Space.SINGLE_SPACE);
                if (!(argument instanceof J.Identifier || argument instanceof J.FieldAccess ||
                      argument instanceof J.MethodInvocation || argument instanceof J.NewClass ||
                      argument instanceof J.Parentheses)) {
                    operand = new J.Parentheses<>(randomId(), Space.SINGLE_SPACE, Markers.EMPTY,
                            JRightPadded.build(argument.withPrefix(Space.EMPTY)));
                }
                J.TypeCast raw = new J.TypeCast(randomId(), argument.getPrefix(), Markers.EMPTY,
                        parentheses(predicateName(qualified)), operand);

                List<JRightPadded<Expression>> typeArguments = new ArrayList<>();
                for (JavaType typeParameter : map.getTypeParameters()) {
                    TypeTree typeArgument = typeTree(typeParameter);
                    if (typeArgument == null) {
                        return raw;
                    }
                    typeArguments.add(JRightPadded.build((Expression) typeArgument.withPrefix(
                            typeArguments.isEmpty() ? Space.EMPTY : Space.SINGLE_SPACE)));
                }
                J.ParameterizedType typed = new J.ParameterizedType(randomId(), Space.EMPTY, Markers.EMPTY,
                        (NameTree) predicateName(qualified), JContainer.build(Space.EMPTY, typeArguments, Markers.EMPTY),
                        new JavaType.Parameterized(null, JavaType.ShallowClass.build(PREDICATE), map.getTypeParameters()));
                J.TypeCast cast = new J.TypeCast(randomId(), argument.getPrefix(), Markers.EMPTY, parentheses(typed),
                        raw.withPrefix(Space.SINGLE_SPACE));
                doAfterVisit(ShortenFullyQualifiedTypeReferences.modifyOnly(cast));
                return cast;
            }

            private TypeTree predicateName(boolean qualified) {
                return qualified ? TypeTree.build(PREDICATE) :
                        new J.Identifier(randomId(), Space.EMPTY, Markers.EMPTY, emptyList(), "Predicate",
                                JavaType.ShallowClass.build(PREDICATE), null);
            }

            /**
             * Whether the file names another type {@code Predicate}, such as {@code java.util.function.Predicate}.
             */
            private boolean importsOtherPredicate() {
                J.CompilationUnit cu = getCursor().firstEnclosing(J.CompilationUnit.class);
                if (cu == null) {
                    return true;
                }
                for (J.Import anImport : cu.getImports()) {
                    if (!anImport.isStatic() && "Predicate".equals(anImport.getClassName()) &&
                        !PREDICATE.equals(anImport.getTypeName())) {
                        return true;
                    }
                }
                return false;
            }
        });
    }

    private static J.ControlParentheses<TypeTree> parentheses(TypeTree type) {
        return new J.ControlParentheses<>(randomId(), Space.EMPTY, Markers.EMPTY, JRightPadded.build(type));
    }

    /**
     * The fully qualified type, which {@link ShortenFullyQualifiedTypeReferences} shortens where it can, or null
     * for a type that can't be written in a cast, such as a wildcard or a captured type.
     */
    private static @Nullable TypeTree typeTree(JavaType type) {
        if (type instanceof JavaType.Parameterized) {
            JavaType.Parameterized parameterized = (JavaType.Parameterized) type;
            TypeTree clazz = typeTree(parameterized.getType());
            if (clazz == null) {
                return null;
            }
            List<JRightPadded<Expression>> typeArguments = new ArrayList<>();
            for (JavaType typeParameter : parameterized.getTypeParameters()) {
                TypeTree typeArgument = typeTree(typeParameter);
                if (typeArgument == null) {
                    return null;
                }
                typeArguments.add(JRightPadded.build((Expression) typeArgument.withPrefix(
                        typeArguments.isEmpty() ? Space.EMPTY : Space.SINGLE_SPACE)));
            }
            return new J.ParameterizedType(randomId(), Space.EMPTY, Markers.EMPTY, (NameTree) clazz,
                    JContainer.build(Space.EMPTY, typeArguments, Markers.EMPTY), parameterized);
        }
        if (type instanceof JavaType.Class) {
            JavaType.Class clazz = (JavaType.Class) type;
            TypeTree name = TypeTree.build(clazz.getFullyQualifiedName().replace('$', '.'));
            if (name instanceof J.FieldAccess) {
                return ((J.FieldAccess) name).withType(clazz);
            }
            return name instanceof J.Identifier ? ((J.Identifier) name).withType(clazz) : null;
        }
        if (type instanceof JavaType.GenericTypeVariable && !"?".equals(((JavaType.GenericTypeVariable) type).getName())) {
            return new J.Identifier(randomId(), Space.EMPTY, Markers.EMPTY, emptyList(),
                    ((JavaType.GenericTypeVariable) type).getName(), type, null);
        }
        return null;
    }

    /**
     * The {@code Predicate<K, V>} the type is or implements, or null when it is raw.
     */
    private static JavaType.@Nullable Parameterized predicateType(@Nullable JavaType type, int depth) {
        if (type instanceof JavaType.Parameterized && PREDICATE.equals(((JavaType.Parameterized) type).getFullyQualifiedName())) {
            return (JavaType.Parameterized) type;
        }
        JavaType.FullyQualified fullyQualified = TypeUtils.asFullyQualified(type);
        if (fullyQualified == null || depth > 10) {
            return null;
        }
        for (JavaType.FullyQualified anInterface : fullyQualified.getInterfaces()) {
            JavaType.Parameterized predicate = predicateType(anInterface, depth + 1);
            if (predicate != null) {
                return predicate;
            }
        }
        return predicateType(fullyQualified.getSupertype(), depth + 1);
    }

    private static boolean sameTypes(List<JavaType> predicate, List<JavaType> map) {
        if (predicate.size() != map.size()) {
            return true;
        }
        for (int i = 0; i < predicate.size(); i++) {
            JavaType p = predicate.get(i);
            JavaType q = map.get(i);
            if (p instanceof JavaType.GenericTypeVariable || q instanceof JavaType.GenericTypeVariable ||
                p instanceof JavaType.Unknown || q instanceof JavaType.Unknown) {
                continue;
            }
            if (!TypeUtils.isOfType(p, q)) {
                return false;
            }
        }
        return true;
    }
}
