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

import lombok.Getter;
import org.jspecify.annotations.Nullable;
import org.openrewrite.Cursor;
import org.openrewrite.ExecutionContext;
import org.openrewrite.ScanningRecipe;
import org.openrewrite.Tree;
import org.openrewrite.TreeVisitor;
import org.openrewrite.aws.sdk.table.AwsSdkV1Remnants;
import org.openrewrite.internal.ListUtils;
import org.openrewrite.java.AnnotationMatcher;
import org.openrewrite.java.JavaIsoVisitor;
import org.openrewrite.java.JavaTemplate;
import org.openrewrite.java.JavaVisitor;
import org.openrewrite.java.search.UsesType;
import org.openrewrite.java.tree.*;
import org.openrewrite.marker.Markers;
import org.openrewrite.marker.SearchResult;
import org.openrewrite.trait.Comments;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Pattern;

import static java.util.Collections.*;
import static org.openrewrite.Tree.randomId;

/**
 * v1 request and model objects are mutable, so code builds one in one place and sets or "withs" values on it elsewhere. v2's are
 * immutable: v2-migration rebuilds them only for a {@code setX} statement on a variable, and renames every other {@code withX}
 * to a method only the builder has.
 */
public class CompleteV2ModelMutations extends ScanningRecipe<CompleteV2ModelMutations.Accumulator> {

    private static final Pattern V2_MODEL = Pattern.compile("software\\.amazon\\.awssdk\\.services\\.[a-z0-9]+\\.model\\.[A-Z][A-Za-z0-9]*");
    private static final Set<String> MODEL_METHODS = new HashSet<>(Arrays.asList("equals", "equalsBySdkFields", "getValueForField",
            "copy", "toBuilder", "fromValue", "knownValues", "builder", "serializableBuilderClass", "sdkFields", "sdkFieldNameToField",
            "hashCode", "toString", "getClass", "wait", "notify", "notifyAll", "compareTo"));

    @Getter
    final String displayName = "Rebuild immutable AWS SDK v2 models that v1 code mutated";

    @Getter
    final String description = "Runs after `software.amazon.awssdk.v2migration.AwsSdkJavaV1ToV2`. A v1 `withX(..)` or `setX(..)` " +
            "statement on a request or model object becomes `r = r.toBuilder().x(..).build()`, and a `withX(..)` inside an " +
            "expression becomes `r.toBuilder().x(..).build()`. A setter on a model reached through getters, `r.a().setX(..)`, rebuilds " +
            "every model on the way, and a `r.xs().forEach(x -> ..)` whose body rebuilds the element maps the rebuilt elements " +
            "into a new list stored back into `r`. A private void method that rebuilds a parameter it was given returns " +
            "the rebuilt value, and its callers in the class store it back, so the change still reaches them. A non-private method " +
            "that set fields of a v1 request parameter does the same with its callers anywhere in the repository; a caller that " +
            "passes an expression rather than a variable is marked, since there is nothing to store the rebuilt value in. A " +
            "rebuild of a for-each variable, a lambda parameter or a parameter the callers cannot get back would be lost, so it " +
            "is left as a call without the reassignment, which does not compile, and is marked. Where the variable is read again, " +
            "the rebuild is right for those reads, so it stays and is marked.";

    private static final Pattern V1_MODEL = Pattern.compile("com\\.amazonaws\\.services\\.[a-z0-9]+\\.model\\..*");

    private static final String LOST_REBUILD = "v2 models are immutable, and rebuilding";

    private static final String LIFTED_ELEMENT = "LIFTED_FOR_EACH_ELEMENT";

    @Getter
    final transient AwsSdkV1Remnants remnants = new AwsSdkV1Remnants(this);

    private static final AnnotationMatcher OVERRIDE = new AnnotationMatcher("@java.lang.Override");

    public static class Accumulator {
        // declaring type#name/arity of non-private methods that mutated a v1 model parameter, to the parameter's index
        final Map<String, Integer> mutating = new ConcurrentHashMap<>();
        final Set<String> overridden = ConcurrentHashMap.newKeySet();
        final Map<String, Set<String>> declarations = new ConcurrentHashMap<>();
    }

    @Override
    public Accumulator getInitialValue(ExecutionContext ctx) {
        return new Accumulator();
    }

    static String key(JavaType.@Nullable FullyQualified declaring, String name, int arity) {
        return (declaring == null ? "" : declaring.getFullyQualifiedName()) + "#" + name + "/" + arity;
    }

    /**
     * Runs on the v1 code, before v2-migration: finds non-private void methods whose v1 request or model parameter is set
     * through statements, which v1 callers saw through the shared object.
     */
    @Override
    public TreeVisitor<?, ExecutionContext> getScanner(Accumulator acc) {
        return new JavaIsoVisitor<>() {
            @Override
            public J.MethodDeclaration visitMethodDeclaration(J.MethodDeclaration method, ExecutionContext ctx) {
                J.MethodDeclaration md = super.visitMethodDeclaration(method, ctx);
                JavaType.Method mt = md.getMethodType();
                if (mt == null || md.getBody() == null || md.hasModifier(J.Modifier.Type.Private) ||
                    md.getReturnTypeExpression() == null || md.getReturnTypeExpression().getType() != JavaType.Primitive.Void) {
                    return md;
                }
                String key = key(mt.getDeclaringType(), md.getSimpleName(), md.getParameters().size());
                acc.declarations.computeIfAbsent(md.getSimpleName() + "/" + md.getParameters().size(), k -> ConcurrentHashMap.newKeySet())
                        .add(mt.getDeclaringType().getFullyQualifiedName());
                if (md.getLeadingAnnotations().stream().anyMatch(OVERRIDE::matches)) {
                    acc.overridden.add(key);
                    return md;
                }
                Map<String, Integer> params = new HashMap<>();
                for (int i = 0; i < md.getParameters().size(); i++) {
                    if (md.getParameters().get(i) instanceof J.VariableDeclarations) {
                        J.VariableDeclarations p = (J.VariableDeclarations) md.getParameters().get(i);
                        JavaType.FullyQualified fq = TypeUtils.asFullyQualified(p.getType());
                        if (p.getVariables().size() == 1 && fq != null && V1_MODEL.matcher(fq.getFullyQualifiedName()).matches() &&
                            fq.getKind() != JavaType.FullyQualified.Kind.Enum) {
                            params.put(p.getVariables().get(0).getSimpleName(), i);
                        }
                    }
                }
                if (params.isEmpty()) {
                    return md;
                }
                Set<Integer> mutated = new HashSet<>();
                new JavaIsoVisitor<Integer>() {
                    @Override
                    public J.MethodInvocation visitMethodInvocation(J.MethodInvocation m, Integer p) {
                        if (getCursor().getParentTreeCursor().getValue() instanceof J.Block && m.getArguments().size() == 1 &&
                            (m.getSimpleName().startsWith("set") || m.getSimpleName().startsWith("with"))) {
                            Expression root = m.getSelect();
                            while (root instanceof J.MethodInvocation) {
                                root = ((J.MethodInvocation) root).getSelect();
                            }
                            if (root instanceof J.Identifier && params.containsKey(((J.Identifier) root).getSimpleName())) {
                                mutated.add(params.get(((J.Identifier) root).getSimpleName()));
                            }
                        }
                        return super.visitMethodInvocation(m, p);
                    }

                    @Override
                    public J.Lambda visitLambda(J.Lambda l, Integer p) {
                        return l;
                    }
                }.visit(md.getBody(), 0);
                if (mutated.size() == 1) {
                    acc.mutating.put(key, mutated.iterator().next());
                }
                return md;
            }
        };
    }

    @Override
    public TreeVisitor<?, ExecutionContext> getVisitor(Accumulator acc) {
        Map<String, Integer> mutating = new HashMap<>(acc.mutating);
        mutating.keySet().removeAll(acc.overridden);
        // A same-named method in another class may override this one
        mutating.keySet().removeIf(k -> acc.declarations.getOrDefault(k.substring(k.indexOf('#') + 1), emptySet()).size() > 1);
        return JavaOnly.check(new UsesType<>("software.amazon.awssdk.services..*", true), new JavaVisitor<ExecutionContext>() {

            @Override
            public J visitMethodDeclaration(J.MethodDeclaration method, ExecutionContext ctx) {
                J.MethodDeclaration md = (J.MethodDeclaration) super.visitMethodDeclaration(method, ctx);
                JavaType.Method mt = md.getMethodType();
                Integer index = mt == null ? null : mutating.get(key(mt.getDeclaringType(), md.getSimpleName(), md.getParameters().size()));
                if (index == null || md.getBody() == null || md.getReturnTypeExpression() == null ||
                    md.getReturnTypeExpression().getType() != JavaType.Primitive.Void ||
                    !(md.getParameters().get(index) instanceof J.VariableDeclarations) ||
                    !isV2ModelType(((J.VariableDeclarations) md.getParameters().get(index)).getType())) {
                    return md.getReturnTypeExpression() != null && md.getReturnTypeExpression().getType() == JavaType.Primitive.Void &&
                           rebuiltParameter(md) == null ? discardParameterRebuilds(md, ctx) : md;
                }
                return returnParameter(md, index);
            }

            /**
             * Whether this call is a link of a statement chain on a variable whose rebuild would be lost, which stays as is.
             */
            private boolean inDiscardedStatement() {
                Cursor c = getCursor();
                Expression root = c.getValue();
                while (c.getParentTreeCursor().getValue() instanceof J.MethodInvocation &&
                       ((J.MethodInvocation) c.getParentTreeCursor().getValue()).getSelect() == c.getValue()) {
                    c = c.getParentTreeCursor();
                }
                if (!(c.getParentTreeCursor().getValue() instanceof J.Block)) {
                    return false;
                }
                if (isLostRebuild(c.getValue())) {
                    return true;
                }
                while (root instanceof J.MethodInvocation) {
                    root = ((J.MethodInvocation) root).getSelect();
                }
                return root instanceof J.Identifier && discardingScope(((J.Identifier) root).getSimpleName(), getCursor()) != null;
            }

            /**
             * In a void method whose callers do not store the rebuilt parameter back, a rebuild never reaches the caller's object.
             */
            private J.MethodDeclaration discardParameterRebuilds(J.MethodDeclaration md, ExecutionContext ctx) {
                Set<String> params = new HashSet<>();
                for (Statement p : md.getParameters()) {
                    if (p instanceof J.VariableDeclarations) {
                        for (J.VariableDeclarations.NamedVariable v : ((J.VariableDeclarations) p).getVariables()) {
                            params.add(v.getSimpleName());
                        }
                    }
                }
                Cursor parent = getCursor().getParentOrThrow();
                return (J.MethodDeclaration) new JavaVisitor<ExecutionContext>() {
                    @Override
                    public J visitClassDeclaration(J.ClassDeclaration cd, ExecutionContext ctx) {
                        return cd;
                    }

                    @Override
                    public J visitAssignment(J.Assignment assignment, ExecutionContext ctx) {
                        String name = rebuiltVariable(assignment, getCursor());
                        return name != null && params.contains(name) && !isLostRebuild(assignment) ?
                                discardRebuild(assignment, "a parameter, whose caller keeps the object v1 changed in place", getCursor(), ctx) :
                                super.visitAssignment(assignment, ctx);
                    }
                }.visitNonNull(md, ctx, parent);
            }

            @Override
            public J visitAssignment(J.Assignment assignment, ExecutionContext ctx) {
                J j = super.visitAssignment(assignment, ctx);
                if (!(j instanceof J.Assignment)) {
                    return j;
                }
                J.Assignment a = (J.Assignment) j;
                String name = rebuiltVariable(a, getCursor());
                String scope = name == null || isLostRebuild(a) ? null : discardingScope(name, getCursor());
                return scope == null ? a : discardRebuild(a, scope, getCursor(), ctx);
            }

            /**
             * {@code x = x.toBuilder().a(v).build();} becomes {@code x.a(v);} where nothing would see the rebuilt model, so it is
             * not silently lost. Where the variable is read again, the rebuild is right for those reads and stays.
             */
            private J discardRebuild(J.Assignment a, String scope, Cursor cursor, ExecutionContext ctx) {
                J.MethodInvocation build = (J.MethodInvocation) a.getAssignment();
                String message = lostRebuild(a, a.getVariable(), scope, cursor, ctx);
                if (!(build.getSelect() instanceof J.MethodInvocation) ||
                    "toBuilder".equals(((J.MethodInvocation) build.getSelect()).getSimpleName()) ||
                    readElsewhere(((J.Identifier) a.getVariable()).getSimpleName(), a, cursor)) {
                    return SearchResult.found(a, message);
                }
                return SearchResult.found(withoutToBuilder((J.MethodInvocation) build.getSelect()).withPrefix(a.getPrefix()), message);
            }

            private String lostRebuild(Statement statement, Expression variable, String scope, Cursor cursor, ExecutionContext ctx) {
                Cursor parent = cursor.getParentOrThrow();
                String message = LOST_REBUILD + " `" + variable.printTrimmed(parent) + "`, " + scope +
                                 ", does not reach the object v1 changed in place: rebuild the object that holds it instead";
                remnants.insertRow(ctx, new AwsSdkV1Remnants.Row(cursor.firstEnclosingOrThrow(JavaSourceFile.class).getSourcePath().toString(),
                        "code", statement.printTrimmed(parent), AwsSdkV1Remnants.UNMIGRATABLE, message));
                return message;
            }

            private J.MethodInvocation withoutToBuilder(J.MethodInvocation link) {
                J.MethodInvocation select = (J.MethodInvocation) Objects.requireNonNull(link.getSelect());
                if ("toBuilder".equals(select.getSimpleName())) {
                    return link.withSelect(Objects.requireNonNull(select.getSelect()));
                }
                return link.withSelect(withoutToBuilder(select));
            }

            private @Nullable J storeResult(J.MethodInvocation call) {
                JavaType.Method mt = call.getMethodType();
                Integer index = mt == null ? null : mutating.get(key(mt.getDeclaringType(), call.getSimpleName(), call.getArguments().size()));
                if (index == null || !(getCursor().getParentTreeCursor().getValue() instanceof J.Block)) {
                    return null;
                }
                Expression arg = call.getArguments().get(index);
                if (!(arg instanceof J.Identifier) && !(arg instanceof J.FieldAccess)) {
                    return SearchResult.found(call, "Returns the rebuilt request, which v1 updated in place; store it where this caller needs it");
                }
                return new J.Assignment(randomId(), call.getPrefix(), Markers.EMPTY, arg.withPrefix(Space.EMPTY),
                        JLeftPadded.build((Expression) call.withPrefix(Space.SINGLE_SPACE)).withBefore(Space.SINGLE_SPACE),
                        arg.getType());
            }

            @Override
            public J visitMethodInvocation(J.MethodInvocation method, ExecutionContext ctx) {
                String element = liftableForEach(method, getCursor());
                if (element != null) {
                    getCursor().putMessage(LIFTED_ELEMENT, element);
                }
                J j = super.visitMethodInvocation(method, ctx);
                if (!(j instanceof J.MethodInvocation)) {
                    return j;
                }
                J.MethodInvocation m = (J.MethodInvocation) j;
                if (element != null) {
                    return liftForEach(method, m, element);
                }
                J stored = storeResult(m);
                if (stored != null) {
                    return stored;
                }
                // Already left as is, as a rebuild there would be lost
                if (isLostRebuild(m)) {
                    return m;
                }
                J lost = lostWithers(method, m, ctx);
                if (lost != null) {
                    return lost;
                }
                J chained = chainedSetters(method, ctx);
                if (chained != null) {
                    return chained;
                }
                Expression select = m.getSelect();
                if (select == null || m.getArguments().size() != 1 || m.getArguments().get(0) instanceof J.Empty ||
                    !isV2Model(select) || MODEL_METHODS.contains(m.getSimpleName()) ||
                    V2MigrationScope.isMockitoStubbedOrVerified(getCursor())) {
                    return m;
                }
                String property = property(m.getSimpleName());
                boolean statement = getCursor().getParentTreeCursor().getValue() instanceof J.Block;
                if (statement && select instanceof J.Identifier && discardingScope(((J.Identifier) select).getSimpleName(), getCursor()) != null) {
                    return m;
                }
                if (statement && (select instanceof J.Identifier || select instanceof J.FieldAccess)) {
                    return JavaTemplate.builder("#{any()} = #{any()}.toBuilder()." + property + "(#{any()}).build()")
                            .contextSensitive()
                            .build()
                            .apply(getCursor(), method.getCoordinates().replace(), select, select, m.getArguments().get(0));
                }
                if (statement && select instanceof J.MethodInvocation) {
                    J nested = nestedSetter(method, m, property, ctx);
                    if (nested != null) {
                        return nested;
                    }
                }
                if (!statement && !inDiscardedStatement()) {
                    return JavaTemplate.apply("#{any()}.toBuilder()." + property + "(#{any()}).build()", getCursor(), method.getCoordinates().replace(), select, m.getArguments().get(0));
                }
                return m;
            }

            /**
             * Wither statements on a for-each variable or lambda parameter, which v2-migration left as builder-only calls. They are
             * rebuilt where the variable is read again, and are marked either way, as the rebuild does not reach the element.
             */
            private @Nullable J lostWithers(J.MethodInvocation original, J.MethodInvocation m, ExecutionContext ctx) {
                if (!(getCursor().getParentTreeCursor().getValue() instanceof J.Block) || V2MigrationScope.isMockitoStubbedOrVerified(getCursor())) {
                    return null;
                }
                List<J.MethodInvocation> links = new ArrayList<>();
                Expression e = m;
                while (e instanceof J.MethodInvocation) {
                    J.MethodInvocation link = (J.MethodInvocation) e;
                    if (link.getArguments().size() != 1 || link.getArguments().get(0) instanceof J.Empty ||
                        MODEL_METHODS.contains(link.getSimpleName())) {
                        return null;
                    }
                    links.add(0, link);
                    e = link.getSelect();
                }
                if (!(e instanceof J.Identifier) || !isV2Model(e)) {
                    return null;
                }
                String scope = discardingScope(((J.Identifier) e).getSimpleName(), getCursor());
                if (scope == null) {
                    return null;
                }
                String message = lostRebuild(m, e, scope, getCursor(), ctx);
                String variable = ((J.Identifier) e).getSimpleName();
                // a final or captured variable can't take the reassignment
                if (!readElsewhere(variable, original, getCursor()) || !reassignable(variable, getCursor())) {
                    return SearchResult.found(m, message);
                }
                StringBuilder code = new StringBuilder("#{any()} = #{any()}.toBuilder()");
                List<Object> args = new ArrayList<>(Arrays.asList(e, e));
                for (J.MethodInvocation link : links) {
                    code.append('.').append(property(link.getSimpleName())).append("(#{any()})");
                    args.add(link.getArguments().get(0));
                }
                J rebuilt = JavaTemplate.builder(code.append(".build()").toString())
                        .contextSensitive()
                        .build()
                        .apply(getCursor(), original.getCoordinates().replace(), args.toArray());
                return SearchResult.found(rebuilt, message);
            }

            /**
             * A v1 setter on a model reached through getters, such as {@code r.getA().setB(v);}, which v2-migration leaves as
             * {@code r.a().setB(v);}, rebuilds every model on the way: {@code r = r.toBuilder().a(r.a().toBuilder().b(v).build()).build();}.
             */
            private @Nullable J nestedSetter(J.MethodInvocation original, J.MethodInvocation m, String property, ExecutionContext ctx) {
                List<Expression> chain = new ArrayList<>();
                Expression e = m.getSelect();
                while (e instanceof J.MethodInvocation) {
                    J.MethodInvocation getter = (J.MethodInvocation) e;
                    if (!(getter.getArguments().isEmpty() || getter.getArguments().get(0) instanceof J.Empty) ||
                        MODEL_METHODS.contains(getter.getSimpleName()) || !isV2ModelType(getter.getType())) {
                        return null;
                    }
                    chain.add(0, getter);
                    e = getter.getSelect();
                }
                if (!(e instanceof J.Identifier || e instanceof J.FieldAccess) || !isV2Model(e) ||
                    V2MigrationScope.isMockitoStubbedOrVerified(getCursor())) {
                    return null;
                }
                chain.add(0, e);
                String code = "#{any()}.toBuilder()." + property + "(#{any()}).build()";
                List<Object> args = new ArrayList<>(Arrays.asList(chain.get(chain.size() - 1), m.getArguments().get(0)));
                for (int i = chain.size() - 1; i > 0; i--) {
                    code = "#{any()}.toBuilder()." + getterProperty(((J.MethodInvocation) chain.get(i)).getSimpleName()) + "(" + code + ").build()";
                    args.add(0, chain.get(i - 1));
                }
                args.add(0, e);
                String scope = e instanceof J.Identifier ? discardingScope(((J.Identifier) e).getSimpleName(), getCursor()) : null;
                if (scope != null) {
                    String message = lostRebuild(m, e, scope, getCursor(), ctx);
                    String variable = ((J.Identifier) e).getSimpleName();
                    if (!readElsewhere(variable, original, getCursor()) || !reassignable(variable, getCursor())) {
                        return SearchResult.found(m, message);
                    }
                    return SearchResult.found(JavaTemplate.builder("#{any()} = " + code).contextSensitive().build()
                            .apply(getCursor(), original.getCoordinates().replace(), args.toArray()), message);
                }
                return JavaTemplate.builder("#{any()} = " + code)
                        .contextSensitive()
                        .build()
                        .apply(getCursor(), original.getCoordinates().replace(), args.toArray());
            }

            /**
             * {@code r.xs().forEach(x -> { ... })} where the body rebuilds {@code x}: v1 changed each element of the list in place,
             * so the rebuilt elements are mapped into a new list that is stored back into a rebuilt {@code r}.
             */
            private J liftForEach(J.MethodInvocation original, J.MethodInvocation m, String element) {
                J.Lambda lambda = (J.Lambda) m.getArguments().get(0);
                J.Block body = (J.Block) lambda.getBody();
                boolean rebuilt = false;
                for (Statement st : body.getStatements()) {
                    rebuilt |= st instanceof J.Assignment && ((J.Assignment) st).getVariable() instanceof J.Identifier &&
                               element.equals(((J.Identifier) ((J.Assignment) st).getVariable()).getSimpleName()) &&
                               rebuilds(((J.Assignment) st).getAssignment());
                }
                if (!rebuilt) {
                    return m;
                }
                J.Identifier ref = new J.Identifier(randomId(), Space.SINGLE_SPACE, Markers.EMPTY, emptyList(), element,
                        ((J.VariableDeclarations) lambda.getParameters().getParameters().get(0)).getVariables().get(0).getType(), null);
                Statement last = body.getStatements().get(body.getStatements().size() - 1);
                body = body.withStatements(ListUtils.concat(body.getStatements(),
                        new J.Return(randomId(), last.getPrefix(), Markers.EMPTY, ref)));
                J.MethodInvocation getter = (J.MethodInvocation) Objects.requireNonNull(m.getSelect());
                Expression model = Objects.requireNonNull(getter.getSelect());
                maybeAddImport("java.util.stream.Collectors");
                return JavaTemplate.builder("#{any()} = #{any()}.toBuilder()." + getterProperty(getter.getSimpleName()) +
                                            "(#{any()}.stream().map(#{any()}).collect(Collectors.toList())).build()")
                        .contextSensitive()
                        .imports("java.util.stream.Collectors")
                        .build()
                        .apply(getCursor(), original.getCoordinates().replace(), model, model, getter, lambda.withBody(body));
            }

            /**
             * A statement of several v1 setters chained on one model, such as {@code r.withA(a).withB(b);}, rebuilds it once.
             */
            private @Nullable J chainedSetters(J.MethodInvocation original, ExecutionContext ctx) {
                if (!(getCursor().getParentTreeCursor().getValue() instanceof J.Block) || V2MigrationScope.isMockitoStubbedOrVerified(getCursor())) {
                    return null;
                }
                List<J.MethodInvocation> links = new ArrayList<>();
                Expression e = original;
                while (e instanceof J.MethodInvocation) {
                    J.MethodInvocation link = (J.MethodInvocation) e;
                    if (link.getArguments().size() != 1 || link.getArguments().get(0) instanceof J.Empty ||
                        MODEL_METHODS.contains(link.getSimpleName())) {
                        return null;
                    }
                    links.add(0, link);
                    e = link.getSelect();
                }
                if (links.size() < 2 || !(e instanceof J.Identifier || e instanceof J.FieldAccess) || !isV2Model(e) ||
                    e instanceof J.Identifier && discardingScope(((J.Identifier) e).getSimpleName(), getCursor()) != null) {
                    return null;
                }
                StringBuilder code = new StringBuilder("#{any()} = #{any()}.toBuilder()");
                List<Object> args = new ArrayList<>(Arrays.asList(e, e));
                for (J.MethodInvocation link : links) {
                    code.append('.').append(property(link.getSimpleName())).append("(#{any()})");
                    args.add(link.getArguments().get(0));
                }
                return JavaTemplate.builder(code.append(".build()").toString())
                        .contextSensitive()
                        .build()
                        .apply(getCursor(), original.getCoordinates().replace(), args.toArray());
            }

            @Override
            public J visitBlock(J.Block block, ExecutionContext ctx) {
                J.Block b = (J.Block) super.visitBlock(block, ctx);
                return b.withStatements(foldRebuilds(b.getStatements(), new Cursor(getCursor().getParentOrThrow(), b)));
            }

            @Override
            public J visitClassDeclaration(J.ClassDeclaration classDecl, ExecutionContext ctx) {
                J.ClassDeclaration c = (J.ClassDeclaration) super.visitClassDeclaration(classDecl, ctx);
                Map<String, Integer> returning = new HashMap<>();
                c = c.withBody(c.getBody().withStatements(ListUtils.map(c.getBody().getStatements(), s -> {
                    if (!(s instanceof J.MethodDeclaration)) {
                        return s;
                    }
                    J.MethodDeclaration md = (J.MethodDeclaration) s;
                    Integer index = rebuiltParameter(md);
                    if (index == null) {
                        return s;
                    }
                    returning.put(md.getSimpleName() + "/" + md.getParameters().size(), index);
                    return returnParameter(md, index);
                })));
                if (returning.isEmpty()) {
                    return c;
                }
                return new JavaIsoVisitor<Integer>() {
                    @Override
                    public J.Block visitBlock(J.Block block, Integer p) {
                        J.Block b = super.visitBlock(block, p);
                        return b.withStatements(ListUtils.map(b.getStatements(), s -> {
                            if (!(s instanceof J.MethodInvocation)) {
                                return s;
                            }
                            J.MethodInvocation call = (J.MethodInvocation) s;
                            Integer index = returning.get(call.getSimpleName() + "/" + call.getArguments().size());
                            if (index == null || !(call.getSelect() == null || call.getSelect() instanceof J.Identifier &&
                                                                         "this".equals(((J.Identifier) call.getSelect()).getSimpleName())) ||
                                !(call.getArguments().get(index) instanceof J.Identifier)) {
                                return s;
                            }
                            J.Identifier target = (J.Identifier) call.getArguments().get(index);
                            return new J.Assignment(randomId(), call.getPrefix(), Markers.EMPTY, target.withPrefix(Space.EMPTY),
                                    JLeftPadded.build((Expression) call.withPrefix(Space.SINGLE_SPACE)).withBefore(Space.SINGLE_SPACE),
                                    target.getType());
                        }));
                    }
                }.visitNonNull(c, 0, getCursor().getParentOrThrow());
            }

            /**
             * The parameter a private void method rebuilds, when it rebuilds exactly one.
             */
            private @Nullable Integer rebuiltParameter(J.MethodDeclaration md) {
                if (md.getBody() == null || !md.hasModifier(J.Modifier.Type.Private) || md.getReturnTypeExpression() == null ||
                    md.getReturnTypeExpression().getType() != JavaType.Primitive.Void) {
                    return null;
                }
                Map<String, Integer> params = new HashMap<>();
                for (int i = 0; i < md.getParameters().size(); i++) {
                    if (md.getParameters().get(i) instanceof J.VariableDeclarations) {
                        J.VariableDeclarations p = (J.VariableDeclarations) md.getParameters().get(i);
                        if (p.getVariables().size() == 1 && isV2ModelType(p.getType())) {
                            params.put(p.getVariables().get(0).getSimpleName(), i);
                        }
                    }
                }
                if (params.isEmpty()) {
                    return null;
                }
                Set<Integer> rebuilt = new HashSet<>();
                boolean[] lambda = {false};
                new JavaIsoVisitor<Integer>() {
                    @Override
                    public J.Lambda visitLambda(J.Lambda l, Integer p) {
                        lambda[0] = true;
                        return l;
                    }

                    @Override
                    public J.Assignment visitAssignment(J.Assignment assignment, Integer p) {
                        if (assignment.getVariable() instanceof J.Identifier &&
                            params.containsKey(((J.Identifier) assignment.getVariable()).getSimpleName()) &&
                            rebuilds(assignment.getAssignment())) {
                            rebuilt.add(params.get(((J.Identifier) assignment.getVariable()).getSimpleName()));
                        }
                        return super.visitAssignment(assignment, p);
                    }
                }.visit(md.getBody(), 0);
                return rebuilt.size() == 1 && !lambda[0] ? rebuilt.iterator().next() : null;
            }

            private J.MethodDeclaration returnParameter(J.MethodDeclaration md, int index) {
                J.VariableDeclarations param = (J.VariableDeclarations) md.getParameters().get(index);
                String name = param.getVariables().get(0).getSimpleName();
                TypeTree type = Objects.requireNonNull(param.getTypeExpression());
                J.Identifier ref = new J.Identifier(randomId(), Space.SINGLE_SPACE, Markers.EMPTY, emptyList(), name,
                        param.getType(), null);
                J.Block body = Objects.requireNonNull(md.getBody());
                body = (J.Block) new JavaIsoVisitor<Integer>() {
                    @Override
                    public J.Return visitReturn(J.Return r, Integer p) {
                        return r.getExpression() == null ? r.withExpression(ref.withId(randomId())) : r;
                    }

                    @Override
                    public J.Lambda visitLambda(J.Lambda l, Integer p) {
                        return l;
                    }

                    @Override
                    public J.ClassDeclaration visitClassDeclaration(J.ClassDeclaration cd, Integer p) {
                        return cd;
                    }
                }.visitNonNull(body, 0);
                List<Statement> statements = body.getStatements();
                if (statements.isEmpty() || !(statements.get(statements.size() - 1) instanceof J.Return)) {
                    Space indent = statements.isEmpty() ? Space.format("\n") : statements.get(statements.size() - 1).getPrefix();
                    body = body.withStatements(ListUtils.concat(statements,
                            new J.Return(randomId(), indent, Markers.EMPTY, ref.withId(randomId()))));
                }
                JavaType.Method mt = md.getMethodType() == null ? null : md.getMethodType().withReturnType(param.getType());
                return md.withReturnTypeExpression(((TypeTree) type.withId(randomId())).withPrefix(md.getReturnTypeExpression().getPrefix()))
                        .withBody(body)
                        .withMethodType(mt)
                        .withName(md.getName().withType(mt));
            }
        });
    }

    /**
     * Rebuilds that directly follow the declaration of the model they rebuild join its builder chain, as v1 code that built a
     * model with setters reads best as one builder.
     */
    private static List<Statement> foldRebuilds(List<Statement> statements, Cursor blockCursor) {
        List<Statement> result = new ArrayList<>(statements.size());
        for (int i = 0; i < statements.size(); i++) {
            Statement st = statements.get(i);
            if (!(st instanceof J.VariableDeclarations) || ((J.VariableDeclarations) st).getVariables().size() != 1 ||
                !isV2ModelType(((J.VariableDeclarations) st).getType())) {
                result.add(st);
                continue;
            }
            J.VariableDeclarations decl = (J.VariableDeclarations) st;
            J.VariableDeclarations.NamedVariable var = decl.getVariables().get(0);
            if (!(var.getInitializer() instanceof J.MethodInvocation) || !"build".equals(((J.MethodInvocation) var.getInitializer()).getSimpleName()) ||
                !(((J.MethodInvocation) var.getInitializer()).getSelect() instanceof J.MethodInvocation)) {
                result.add(st);
                continue;
            }
            J.MethodInvocation build = (J.MethodInvocation) var.getInitializer();
            Expression chain = build.getSelect();
            boolean droppedBucket = false;
            int j = i + 1;
            for (; j < statements.size(); j++) {
                J.MethodInvocation link = rebuildOf(statements.get(j), var.getSimpleName());
                if (link == null || readsVariable(link.getArguments(), var.getSimpleName())) {
                    break;
                }
                if ("bucket".equals(link.getSimpleName()) && TypeUtils.isOfClassType(decl.getType(), "software.amazon.awssdk.services.s3.model.S3Object")) {
                    droppedBucket = true;
                    continue;
                }
                chain = link.withSelect(chain).withArguments(ListUtils.map(link.getArguments(), a -> longLiteral(link, a)));
            }
            if (j == i + 1) {
                result.add(st);
                continue;
            }
            J.VariableDeclarations folded = decl.withVariables(singletonList(var.withInitializer(build.withSelect(chain))));
            if (droppedBucket) {
                folded = Comments.of(new Cursor(blockCursor, folded))
                        .comment(" v1's S3ObjectSummary held its bucket; v2's S3Object does not, the listing request names it");
            }
            result.add(folded);
            i = j - 1;
        }
        return result;
    }

    private static boolean readsVariable(List<Expression> expressions, String name) {
        AtomicBoolean reads = new AtomicBoolean();
        for (Expression x : expressions) {
            new JavaIsoVisitor<Integer>() {
                @Override
                public J.Identifier visitIdentifier(J.Identifier identifier, Integer p) {
                    reads.compareAndSet(false, name.equals(identifier.getSimpleName()) && identifier.getFieldType() != null);
                    return identifier;
                }
            }.visit(x, 0);
        }
        return reads.get();
    }

    /**
     * The {@code p(v)} link of a {@code name = name.toBuilder().p(v).build();} statement.
     */
    private static J.@Nullable MethodInvocation rebuildOf(Statement st, String name) {
        if (!(st instanceof J.Assignment) || !(((J.Assignment) st).getVariable() instanceof J.Identifier) ||
            !name.equals(((J.Identifier) ((J.Assignment) st).getVariable()).getSimpleName()) ||
            !(((J.Assignment) st).getAssignment() instanceof J.MethodInvocation)) {
            return null;
        }
        J.MethodInvocation build = (J.MethodInvocation) ((J.Assignment) st).getAssignment();
        if (!"build".equals(build.getSimpleName()) || !(build.getSelect() instanceof J.MethodInvocation)) {
            return null;
        }
        J.MethodInvocation link = (J.MethodInvocation) build.getSelect();
        if (link.getArguments().size() != 1 || !(link.getSelect() instanceof J.MethodInvocation) ||
            !"toBuilder".equals(((J.MethodInvocation) link.getSelect()).getSimpleName()) ||
            !(((J.MethodInvocation) link.getSelect()).getSelect() instanceof J.Identifier) ||
            !name.equals(((J.Identifier) ((J.MethodInvocation) link.getSelect()).getSelect()).getSimpleName())) {
            return null;
        }
        return link;
    }

    /**
     * v1 setters took primitive longs, so int literals passed to them do not box to v2's {@code Long} properties.
     */
    private static Expression longLiteral(J.MethodInvocation link, Expression arg) {
        if (!(arg instanceof J.Literal) || ((J.Literal) arg).getType() != JavaType.Primitive.Int || ((J.Literal) arg).getValue() == null) {
            return arg;
        }
        JavaType.Method mt = link.getMethodType();
        boolean takesLong = mt != null && mt.getParameterTypes().size() == 1 ?
                TypeUtils.isOfClassType(mt.getParameterTypes().get(0), "java.lang.Long") :
                "size".equals(link.getSimpleName()) || "contentLength".equals(link.getSimpleName());
        if (!takesLong) {
            return arg;
        }
        J.Literal l = (J.Literal) arg;
        return l.withValue(((Number) Objects.requireNonNull(l.getValue())).longValue())
                .withValueSource(l.getValueSource() + "L")
                .withType(JavaType.Primitive.Long);
    }

    /**
     * The variable a {@code x = x.toBuilder()...build();} statement rebuilds.
     */
    private static @Nullable String rebuiltVariable(J.Assignment a, Cursor cursor) {
        if (!(cursor.getParentTreeCursor().getValue() instanceof J.Block) || !(a.getVariable() instanceof J.Identifier) ||
            !(a.getAssignment() instanceof J.MethodInvocation) || !"build".equals(((J.MethodInvocation) a.getAssignment()).getSimpleName()) ||
            !isV2ModelType(a.getVariable().getType())) {
            return null;
        }
        String name = ((J.Identifier) a.getVariable()).getSimpleName();
        for (Expression x = a.getAssignment(); x instanceof J.MethodInvocation; x = ((J.MethodInvocation) x).getSelect()) {
            J.MethodInvocation m = (J.MethodInvocation) x;
            if ("toBuilder".equals(m.getSimpleName())) {
                return m.getSelect() instanceof J.Identifier && name.equals(((J.Identifier) m.getSelect()).getSimpleName()) ? name : null;
            }
        }
        return null;
    }

    /**
     * Where a variable comes from when reassigning it cannot change what v1 code changed in place: a for-each variable or a
     * lambda parameter. Null for a local variable, and for parameters, which are handled with their method.
     */
    private static @Nullable String discardingScope(String name, Cursor cursor) {
        for (Cursor c = cursor.getParent(); c != null; c = c.getParent()) {
            Object v = c.getValue();
            if (v instanceof J.Block) {
                for (Statement s : ((J.Block) v).getStatements()) {
                    if (s instanceof J.VariableDeclarations && declares((J.VariableDeclarations) s, name)) {
                        return null;
                    }
                }
            } else if (v instanceof J.ForEachLoop) {
                Statement variable = ((J.ForEachLoop) v).getControl().getVariable();
                if (variable instanceof J.VariableDeclarations && declares((J.VariableDeclarations) variable, name)) {
                    return "a for-each variable";
                }
            } else if (v instanceof J.Lambda) {
                for (J p : ((J.Lambda) v).getParameters().getParameters()) {
                    if (p instanceof J.VariableDeclarations && declares((J.VariableDeclarations) p, name) ||
                        p instanceof J.Identifier && name.equals(((J.Identifier) p).getSimpleName())) {
                        // Its rebuilds are mapped into the list the model holds, or returned
                        return name.equals(c.getParentTreeCursor().getMessage(LIFTED_ELEMENT)) ||
                               returns((J.Lambda) v, name) ? null : "a lambda parameter";
                    }
                }
            } else if (v instanceof J.MethodDeclaration || v instanceof J.ClassDeclaration) {
                return null;
            }
        }
        return null;
    }

    /**
     * The element of a {@code r.xs().forEach(x -> { ... });} statement, where {@code r} is a v2 model variable or field and
     * {@code xs()} one of its lists of models, so that the rebuilds of {@code x} can be mapped into a list stored back into {@code r}.
     */
    private static @Nullable String liftableForEach(J.MethodInvocation m, Cursor cursor) {
        if (!"forEach".equals(m.getSimpleName()) || m.getArguments().size() != 1 || !(m.getArguments().get(0) instanceof J.Lambda) ||
            !(cursor.getParentTreeCursor().getValue() instanceof J.Block) || !(m.getSelect() instanceof J.MethodInvocation)) {
            return null;
        }
        J.Lambda lambda = (J.Lambda) m.getArguments().get(0);
        J.MethodInvocation getter = (J.MethodInvocation) m.getSelect();
        Expression model = getter.getSelect();
        if (!(lambda.getBody() instanceof J.Block) || ((J.Block) lambda.getBody()).getStatements().isEmpty() ||
            lambda.getParameters().getParameters().size() != 1 ||
            !(lambda.getParameters().getParameters().get(0) instanceof J.VariableDeclarations) ||
            !(getter.getArguments().isEmpty() || getter.getArguments().get(0) instanceof J.Empty) ||
            !TypeUtils.isAssignableTo("java.util.List", getter.getType()) ||
            !(model instanceof J.Identifier || model instanceof J.FieldAccess) || !isV2Model(model) ||
            model instanceof J.Identifier && discardingScope(((J.Identifier) model).getSimpleName(), cursor) != null) {
            return null;
        }
        J.VariableDeclarations param = (J.VariableDeclarations) lambda.getParameters().getParameters().get(0);
        if (param.getVariables().size() != 1 || !isV2ModelType(param.getVariables().get(0).getType())) {
            return null;
        }
        return param.getVariables().get(0).getSimpleName();
    }

    private static boolean returns(J.Lambda lambda, String name) {
        if (!(lambda.getBody() instanceof J.Block) || ((J.Block) lambda.getBody()).getStatements().isEmpty()) {
            return false;
        }
        List<Statement> statements = ((J.Block) lambda.getBody()).getStatements();
        Statement last = statements.get(statements.size() - 1);
        return last instanceof J.Return && ((J.Return) last).getExpression() instanceof J.Identifier &&
               name.equals(((J.Identifier) ((J.Return) last).getExpression()).getSimpleName());
    }

    /**
     * The builder method of the property a getter reads: v2's {@code a()}, or a v1 {@code getA()} v2-migration left.
     */
    private static String getterProperty(String getter) {
        if (getter.startsWith("get") && getter.length() > 3 && Character.isUpperCase(getter.charAt(3))) {
            return Character.toLowerCase(getter.charAt(3)) + getter.substring(4);
        }
        return getter;
    }

    private static boolean isLostRebuild(J j) {
        return j.getMarkers().findAll(SearchResult.class).stream()
                .anyMatch(r -> r.getDescription() != null && r.getDescription().startsWith(LOST_REBUILD));
    }

    /**
     * Whether the for-each variable, lambda parameter or method parameter is read anywhere in its scope besides this statement.
     */
    private static boolean readElsewhere(String name, Statement statement, Cursor cursor) {
        J scope = null;
        for (Cursor c = cursor.getParent(); c != null && scope == null; c = c.getParent()) {
            Object v = c.getValue();
            if (v instanceof J.ForEachLoop && ((J.ForEachLoop) v).getControl().getVariable() instanceof J.VariableDeclarations &&
                declares((J.VariableDeclarations) ((J.ForEachLoop) v).getControl().getVariable(), name) ||
                v instanceof J.Lambda || v instanceof J.MethodDeclaration) {
                scope = (J) v;
            }
        }
        if (scope == null) {
            return true;
        }
        AtomicBoolean read = new AtomicBoolean();
        new JavaIsoVisitor<Integer>() {
            @Override
            public @Nullable J visit(@Nullable Tree tree, Integer p) {
                return read.get() || tree != null && tree.getId().equals(statement.getId()) ? (J) tree : super.visit(tree, p);
            }

            @Override
            public J.Identifier visitIdentifier(J.Identifier identifier, Integer p) {
                Object parent = getCursor().getParentTreeCursor().getValue();
                if (name.equals(identifier.getSimpleName()) && identifier.getFieldType() != null &&
                    !(parent instanceof J.VariableDeclarations.NamedVariable) && !(parent instanceof J.Lambda.Parameters) &&
                    !(parent instanceof J.FieldAccess && ((J.FieldAccess) parent).getName() == identifier)) {
                    read.set(true);
                }
                return identifier;
            }
        }.visit(scope, 0);
        return read.get();
    }

    /**
     * Whether the for-each variable, lambda parameter or method parameter is neither final nor used in a lambda or
     * anonymous class within its scope.
     */
    private static boolean reassignable(String name, Cursor cursor) {
        J scope = null;
        J.VariableDeclarations declaration = null;
        for (Cursor c = cursor.getParent(); c != null && scope == null; c = c.getParent()) {
            Object v = c.getValue();
            if (v instanceof J.ForEachLoop && ((J.ForEachLoop) v).getControl().getVariable() instanceof J.VariableDeclarations &&
                declares((J.VariableDeclarations) ((J.ForEachLoop) v).getControl().getVariable(), name)) {
                scope = (J) v;
                declaration = (J.VariableDeclarations) ((J.ForEachLoop) v).getControl().getVariable();
            } else if (v instanceof J.Lambda || v instanceof J.MethodDeclaration) {
                scope = (J) v;
                List<J> params = v instanceof J.Lambda ? ((J.Lambda) v).getParameters().getParameters() :
                        new ArrayList<>(((J.MethodDeclaration) v).getParameters());
                for (J param : params) {
                    if (param instanceof J.VariableDeclarations && declares((J.VariableDeclarations) param, name)) {
                        declaration = (J.VariableDeclarations) param;
                    }
                }
            }
        }
        if (scope == null || declaration != null && declaration.hasModifier(J.Modifier.Type.Final)) {
            return false;
        }
        AtomicBoolean captured = new AtomicBoolean();
        J declaringScope = scope;
        new JavaIsoVisitor<Integer>() {
            @Override
            public J.Identifier visitIdentifier(J.Identifier identifier, Integer p) {
                if (name.equals(identifier.getSimpleName()) && identifier.getFieldType() != null) {
                    for (Cursor c = getCursor().getParent(); c != null && c.getValue() != declaringScope; c = c.getParent()) {
                        if (c.getValue() instanceof J.Lambda || c.getValue() instanceof J.NewClass && ((J.NewClass) c.getValue()).getBody() != null) {
                            captured.set(true);
                        }
                    }
                }
                return identifier;
            }
        }.visit(scope, 0, cursor.getParentOrThrow());
        return !captured.get();
    }

    private static boolean declares(J.VariableDeclarations declarations, String name) {
        return declarations.getVariables().stream().anyMatch(v -> name.equals(v.getSimpleName()));
    }

    private static boolean rebuilds(Expression e) {
        for (Expression x = e; x instanceof J.MethodInvocation; x = ((J.MethodInvocation) x).getSelect()) {
            if ("toBuilder".equals(((J.MethodInvocation) x).getSimpleName())) {
                return true;
            }
        }
        return false;
    }

    private static String property(String name) {
        String p = name;
        if ((p.startsWith("with") || p.startsWith("set")) && p.length() > (p.startsWith("with") ? 4 : 3) &&
            Character.isUpperCase(p.charAt(p.startsWith("with") ? 4 : 3))) {
            p = p.substring(p.startsWith("with") ? 4 : 3);
            p = Character.toLowerCase(p.charAt(0)) + p.substring(1);
        }
        return p;
    }

    private static boolean isV2Model(Expression select) {
        // A class reference such as StorageClass.fromValue(..) is not an instance
        if (select instanceof J.Identifier && ((J.Identifier) select).getFieldType() == null) {
            return false;
        }
        if (select instanceof J.FieldAccess && ((J.FieldAccess) select).getName().getFieldType() == null) {
            return false;
        }
        return isV2ModelType(select.getType());
    }

    private static boolean isV2ModelType(@Nullable JavaType type) {
        JavaType.FullyQualified fq = TypeUtils.asFullyQualified(type);
        if (fq == null || fq.getKind() == JavaType.FullyQualified.Kind.Enum) {
            return false;
        }
        String name = fq.getFullyQualifiedName();
        return V2_MODEL.matcher(name).matches() && !name.endsWith("Builder") && !name.endsWith("Exception");
    }
}
