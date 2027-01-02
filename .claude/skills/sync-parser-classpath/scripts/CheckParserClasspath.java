import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.lang.classfile.Attributes;
import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.CodeElement;
import java.lang.classfile.CodeModel;
import java.lang.classfile.Instruction;
import java.lang.classfile.Label;
import java.lang.classfile.MethodModel;
import java.lang.classfile.Opcode;
import java.lang.classfile.TypeKind;
import java.lang.classfile.constantpool.StringEntry;
import java.lang.classfile.instruction.*;
import java.lang.constant.ClassDesc;
import java.lang.constant.MethodTypeDesc;
import java.lang.reflect.AccessFlag;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.SortedSet;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.Supplier;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import java.util.zip.GZIPInputStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

import static java.nio.charset.StandardCharsets.ISO_8859_1;
import static java.nio.charset.StandardCharsets.UTF_8;

/// Lists the artifacts that recipe classes pass to `classpathFromResources` and a type table doesn't provide.
///
/// A name matches the way `JavaParser.dependenciesFromResources` matches it: as a regular expression prefix of an
/// artifact's `<artifactId>-<version>`.
///
/// Names are traced through the bytecode: string concatenation, static final fields, `java.util` collections, helper
/// methods, and the arguments that callers pass for a parameter. What can't be traced is listed to check by hand.
///
/// Usage: `java CheckParserClasspath.java [--type-table <classpath.tsv.gz>] [--runtime-classpath <classpath>]
/// <jar or class directory>...`
///
/// Without `--type-table`, the type table is the `META-INF/rewrite/classpath.tsv.gz` of the first jar.
/// The type tables of the jars on `--runtime-classpath` count too, as `TypeTable` reads every one on the classpath.
/// Exits with 1 when a recipe asks for an artifact no type table has.
public class CheckParserClasspath {
    private static final String METHOD = "classpathFromResources";
    private static final String TYPE_TABLE = "META-INF/rewrite/classpath.tsv.gz";

    /// Stands for the part of a name that is only known at runtime. `makeConcatWithConstants` uses the same character.
    private static final char UNKNOWN_PART = '\1';

    private final Map<String, SortedSet<String>> requested = new TreeMap<>();
    private final Map<String, SortedSet<String>> byHand = new TreeMap<>();

    public static void main(String[] args) throws IOException {
        Path typeTable = null;
        String runtimeClasspath = "";
        List<Path> sources = new ArrayList<>();
        for (Iterator<String> it = List.of(args).iterator(); it.hasNext(); ) {
            String arg = it.next();
            if (arg.equals("--type-table") && it.hasNext()) {
                typeTable = Path.of(it.next());
            } else if (arg.equals("--runtime-classpath") && it.hasNext()) {
                runtimeClasspath = it.next();
            } else {
                sources.add(Path.of(arg));
            }
        }
        if (sources.isEmpty()) {
            System.err.println("Usage: java CheckParserClasspath.java [--type-table <classpath.tsv.gz>] " +
                               "[--runtime-classpath <classpath>] <jar or class directory>...");
            System.exit(2);
        }

        byte[] own = typeTable != null ? Files.readAllBytes(typeTable) : typeTableOf(sources.getFirst());
        if (own == null) {
            throw new IllegalArgumentException(sources.getFirst() + " has no " + TYPE_TABLE + "; pass --type-table");
        }
        SortedSet<String> available = artifacts(own);
        SortedSet<String> atRuntime = new TreeSet<>();
        for (String jar : runtimeClasspath.split(File.pathSeparator)) {
            byte[] table = jar.endsWith(".jar") ? typeTableOf(Path.of(jar)) : null;
            if (table != null) {
                atRuntime.addAll(artifacts(table));
            }
        }

        Bytecode bytecode = new Bytecode();
        for (Path source : sources) {
            bytecode.add(source);
        }
        CheckParserClasspath check = new CheckParserClasspath();
        check.scan(bytecode);
        System.exit(check.report(available, atRuntime) ? 0 : 1);
    }

    private static byte[] typeTableOf(Path jar) throws IOException {
        try (ZipFile zip = new ZipFile(jar.toFile())) {
            ZipEntry entry = zip.getEntry(TYPE_TABLE);
            return entry == null ? null : zip.getInputStream(entry).readAllBytes();
        }
    }

    private static SortedSet<String> artifacts(byte[] typeTable) throws IOException {
        SortedSet<String> artifacts = new TreeSet<>();
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(
                new GZIPInputStream(new ByteArrayInputStream(typeTable)), UTF_8))) {
            reader.lines()
                    .skip(1)
                    .map(line -> line.split("\t", 4))
                    .filter(columns -> columns.length > 2)
                    .forEach(columns -> artifacts.add(columns[1] + "-" + columns[2]));
        }
        return artifacts;
    }

    private void scan(Bytecode bytecode) {
        for (String owner : bytecode.classesMentioning(METHOD)) {
            String className = owner.replace('/', '.');
            for (Call call : bytecode.callsIn(owner)) {
                if (!call.name().equals(METHOD)) {
                    continue;
                }
                Names names = call.arguments().getLast().names();
                names.values.forEach(name -> requested.computeIfAbsent(name, k -> new TreeSet<>()).add(className));
                SortedSet<String> reasons = new TreeSet<>(names.unknown);
                if (names.values.isEmpty() && reasons.isEmpty()) {
                    reasons.add("no names found");
                }
                if (!reasons.isEmpty()) {
                    byHand.computeIfAbsent(className, k -> new TreeSet<>()).addAll(reasons);
                }
            }
        }
    }

    private boolean report(Collection<String> available, Collection<String> atRuntime) {
        byHand.forEach((className, reasons) ->
                System.out.printf("not traced, check by hand: %s (%s)%n", className, String.join(", ", reasons)));
        SortedSet<String> present = new TreeSet<>();
        SortedSet<String> presentAtRuntime = new TreeSet<>();
        Map<String, SortedSet<String>> missing = new TreeMap<>();
        requested.forEach((name, classes) -> {
            boolean partlyKnown = name.indexOf(UNKNOWN_PART) >= 0;
            String shown = name.replace(String.valueOf(UNKNOWN_PART), "<?>");
            Pattern prefix = Pattern.compile(name.replace(String.valueOf(UNKNOWN_PART), ".+") + ".*");
            List<String> own = matches(prefix, available);
            List<String> runtime = matches(prefix, atRuntime);
            if (own.isEmpty() && runtime.isEmpty()) {
                missing.put(shown, classes);
            } else if (partlyKnown) {
                SortedSet<String> all = new TreeSet<>(own);
                all.addAll(runtime);
                System.out.printf("partly known, check by hand: %s matches %s, e.g. %s%n",
                        shown, String.join(", ", all), classes.first());
            } else {
                (own.isEmpty() ? presentAtRuntime : present).add(shown);
            }
        });
        System.out.printf("type table: %d artifacts; requested and present: %s%n",
                available.size(), present.isEmpty() ? "none" : String.join(", ", present));
        if (!presentAtRuntime.isEmpty()) {
            System.out.println("only in a runtime dependency's type table: " + String.join(", ", presentAtRuntime));
        }
        missing.forEach((name, classes) -> System.out.printf("MISSING %s (%d classes), e.g. %s%n",
                name, classes.size(), classes.first()));
        return missing.isEmpty();
    }

    private static List<String> matches(Pattern prefix, Collection<String> artifacts) {
        return artifacts.stream().filter(artifact -> prefix.matcher(artifact).matches()).toList();
    }

    /// The strings a value can be or contain, and why there may be more.
    private static class Names {
        final Set<String> values = new LinkedHashSet<>();
        final Set<String> unknown = new LinkedHashSet<>();
    }

    /// A value on the stack, in a variable or in a field. An array or a collection stands for all of its elements.
    /// The order of assignments is ignored, so a value holds everything that ever flows into it.
    private static class Value {
        final boolean wide;
        final Names direct = new Names();
        final Set<Value> sources = new LinkedHashSet<>();
        /// Where paths join, a new value stands for each of the values that arrive there.
        final Set<Value> joined = new LinkedHashSet<>();
        final Set<Value> joinedInto = new LinkedHashSet<>();
        final List<Supplier<Value>> lazySources = new ArrayList<>();
        String template;
        List<Value> templateArguments;

        Value(boolean wide) {
            this.wide = wide;
        }

        static Value of(TypeKind kind) {
            return new Value(kind.slotSize() == 2);
        }

        static Value unknown(TypeKind kind, String reason) {
            Value value = of(kind);
            value.direct.unknown.add(reason);
            return value;
        }

        static Value constant(String constant) {
            Value value = new Value(false);
            value.direct.values.add(constant);
            return value;
        }

        Value from(Value source) {
            if (source != this) {
                sources.add(source);
            }
            return this;
        }

        void join(Value value) {
            joined.add(value);
            value.joinedInto.add(this);
        }

        Names names() {
            Names names = new Names();
            collect(names, new HashSet<>());
            return names;
        }

        private void collect(Names names, Set<Value> visited) {
            if (!visited.add(this)) {
                return;
            }
            names.values.addAll(direct.values);
            if (template != null) {
                names.values.addAll(fillTemplate(visited));
            }
            joined.forEach(value -> value.collect(names, visited));
            lazySources.forEach(source -> source.get().collect(names, visited));
            collectAdded(names, visited, new HashSet<>());
        }

        /// What is added to an array or a collection after paths join is added to the value from before the join too.
        private void collectAdded(Names names, Set<Value> visited, Set<Value> later) {
            if (later.add(this)) {
                names.unknown.addAll(direct.unknown);
                sources.forEach(source -> source.collect(names, visited));
                joinedInto.forEach(value -> value.collectAdded(names, visited, later));
            }
        }

        private Collection<String> fillTemplate(Set<Value> visited) {
            List<String> filled = List.of("");
            Iterator<Value> arguments = templateArguments.iterator();
            for (char c : template.toCharArray()) {
                Collection<String> parts = List.of(String.valueOf(c));
                if (c == UNKNOWN_PART) {
                    Names argument = new Names();
                    arguments.next().collect(argument, new HashSet<>(visited));
                    if (argument.unknown.isEmpty() && !argument.values.isEmpty()) {
                        parts = argument.values;
                    }
                }
                List<String> next = new ArrayList<>();
                for (String prefix : filled) {
                    for (String part : parts) {
                        next.add(prefix + part);
                    }
                }
                filled = next;
            }
            return filled;
        }
    }

    private record Call(String owner, String name, String descriptor, List<Value> arguments) {
    }

    private record Method(List<Value> parameters, Value returned, List<Call> calls, Map<String, Value> staticFields) {
    }

    /// The classes of the scanned jars, interpreted one method at a time and only when a name leads there.
    private static class Bytecode {
        private final Map<String, byte[]> classes = new TreeMap<>();
        private final Map<String, ClassModel> models = new HashMap<>();
        private final Map<String, Method> methods = new HashMap<>();

        void add(Path source) throws IOException {
            if (Files.isDirectory(source)) {
                try (Stream<Path> files = Files.walk(source)) {
                    for (Path file : files.filter(f -> f.toString().endsWith(".class")).toList()) {
                        add(Files.readAllBytes(file));
                    }
                }
                return;
            }
            try (ZipFile zip = new ZipFile(source.toFile())) {
                for (ZipEntry entry : Collections.list(zip.entries())) {
                    if (entry.getName().endsWith(".class") && !entry.getName().startsWith("META-INF/versions/")) {
                        add(zip.getInputStream(entry).readAllBytes());
                    }
                }
            }
        }

        private void add(byte[] bytes) {
            classes.put(ClassFile.of().parse(bytes).thisClass().asInternalName(), bytes);
        }

        List<String> classesMentioning(String... texts) {
            return classes.entrySet().stream()
                    .filter(entry -> {
                        String content = new String(entry.getValue(), ISO_8859_1);
                        return Arrays.stream(texts).allMatch(content::contains);
                    })
                    .map(Map.Entry::getKey)
                    .toList();
        }

        List<Call> callsIn(String owner) {
            return model(owner).methods().stream()
                    .filter(method -> method.code().isPresent())
                    .flatMap(method -> interpret(owner, method).calls().stream())
                    .toList();
        }

        private ClassModel model(String owner) {
            return models.computeIfAbsent(owner, k -> ClassFile.of().parse(classes.get(k)));
        }

        /// The method a call always ends up in, or `null` when it's in another jar or can be overridden.
        private MethodModel target(String owner, String name, String descriptor) {
            if (!classes.containsKey(owner)) {
                return null;
            }
            ClassModel model = model(owner);
            return model.methods().stream()
                    .filter(method -> method.methodName().equalsString(name) && method.methodType().equalsString(descriptor))
                    .filter(method -> method.code().isPresent())
                    .filter(method -> method.flags().has(AccessFlag.STATIC) || method.flags().has(AccessFlag.PRIVATE) ||
                                      method.flags().has(AccessFlag.FINAL) || model.flags().has(AccessFlag.FINAL))
                    .findFirst()
                    .orElse(null);
        }

        private Value returned(Call call, TypeKind kind) {
            MethodModel target = target(call.owner(), call.name(), call.descriptor());
            Value result = Value.of(kind);
            if (target == null) {
                result.direct.unknown.add("the result of " + simpleName(call.owner()) + "." + call.name());
            } else {
                result.lazySources.add(() -> interpret(call.owner(), target).returned());
            }
            return result;
        }

        private Value staticField(String owner, String name, TypeKind kind) {
            Value value = Value.of(kind);
            value.lazySources.add(() -> {
                String reason = "field " + simpleName(owner) + "." + name;
                boolean isFinal = classes.containsKey(owner) && model(owner).fields().stream()
                        .anyMatch(field -> field.fieldName().equalsString(name) && field.flags().has(AccessFlag.FINAL));
                if (!isFinal) {
                    return Value.unknown(kind, reason);
                }
                MethodModel initializer = target(owner, "<clinit>", "()V");
                Value assigned = initializer == null ? null : interpret(owner, initializer).staticFields().get(name);
                if (assigned != null) {
                    return assigned;
                }
                return model(owner).fields().stream()
                        .filter(field -> field.fieldName().equalsString(name))
                        .flatMap(field -> field.findAttribute(Attributes.constantValue()).stream())
                        .filter(constant -> constant.constant() instanceof StringEntry)
                        .map(constant -> Value.constant(((StringEntry) constant.constant()).stringValue()))
                        .findFirst()
                        .orElseGet(() -> Value.unknown(kind, reason));
            });
            return value;
        }

        /// What every call in the scanned classes passes for a parameter.
        private Value passed(String owner, String name, String descriptor, int index, TypeKind kind) {
            Value value = Value.of(kind);
            for (String caller : classesMentioning(owner, name)) {
                for (Call call : callsIn(caller)) {
                    if (call.owner().equals(owner) && call.name().equals(name) && call.descriptor().equals(descriptor)) {
                        value.from(call.arguments().get(index));
                    }
                }
            }
            return value.sources.isEmpty() ? Value.unknown(kind, "a parameter of " + simpleName(owner) + "." + name) : value;
        }

        private Method interpret(String owner, MethodModel method) {
            String name = method.methodName().stringValue();
            String descriptor = method.methodType().stringValue();
            String key = owner + "." + name + descriptor;
            Method known = methods.get(key);
            if (known != null) {
                return known;
            }
            List<Value> parameters = new ArrayList<>();
            boolean isStatic = method.flags().has(AccessFlag.STATIC);
            if (!isStatic) {
                parameters.add(Value.unknown(TypeKind.REFERENCE, "this"));
            }
            boolean callersKnown = target(owner, name, descriptor) != null;
            for (ClassDesc type : method.methodTypeSymbol().parameterList()) {
                TypeKind kind = TypeKind.from(type);
                int index = parameters.size();
                if (callersKnown) {
                    Value parameter = Value.of(kind);
                    parameter.lazySources.add(() -> passed(owner, name, descriptor, index, kind));
                    parameters.add(parameter);
                } else {
                    parameters.add(Value.unknown(kind, "a parameter of " + simpleName(owner) + "." + name));
                }
            }
            Method interpreted = new Method(parameters, new Value(false), new ArrayList<>(), new HashMap<>());
            methods.put(key, interpreted);
            new Interpreter(this, owner, method.code().orElseThrow(), interpreted).run();
            return interpreted;
        }
    }

    /// The variables and the stack at one point in a method.
    private record Frame(Value[] locals, Deque<Value> stack) {
        Frame copy() {
            return new Frame(locals.clone(), new ArrayDeque<>(stack));
        }
    }

    /// Follows values through one method. Each block between jump targets runs once: where paths join, the values join.
    private static class Interpreter {
        private static final Set<String> FROM_ARGUMENTS = Set.of("asList", "of", "copyOf", "concat", "concatAll",
                "singletonList", "singleton", "emptyList", "emptySet", "emptyMap",
                "unmodifiableList", "unmodifiableSet", "unmodifiableCollection", "unmodifiableMap");
        private static final Set<String> INTO_RECEIVER = Set.of("<init>", "add", "addAll", "addFirst", "addLast", "set");
        private static final Set<String> MAP_PUT = Set.of("put", "putIfAbsent");
        private static final Set<String> FROM_RECEIVER = Set.of("get", "getFirst", "getLast", "toArray", "stream", "values",
                "iterator", "next", "subList", "toList", "collect", "sorted", "distinct");
        private static final Set<String> WITHOUT_EFFECT = Set.of("size", "isEmpty", "contains", "containsAll",
                "containsKey", "indexOf", "hasNext", "equals", "hashCode", "toString");

        private final Bytecode bytecode;
        private final String owner;
        private final CodeModel code;
        private final Method method;
        private final List<CodeElement> elements;
        private final Map<Label, Integer> positions = new HashMap<>();
        private final Map<Label, Frame> frames = new HashMap<>();
        private final Set<Label> targets = new HashSet<>();
        private final Deque<Label> pending = new ArrayDeque<>();
        private Frame frame;

        Interpreter(Bytecode bytecode, String owner, CodeModel code, Method method) {
            this.bytecode = bytecode;
            this.owner = owner;
            this.code = code;
            this.method = method;
            this.elements = code.elementList();
        }

        void run() {
            for (int i = 0; i < elements.size(); i++) {
                switch (elements.get(i)) {
                    case LabelTarget label -> positions.put(label.label(), i);
                    case BranchInstruction branch -> targets.add(branch.target());
                    case LookupSwitchInstruction jump -> switchTargets(jump.defaultTarget(), jump.cases());
                    case TableSwitchInstruction jump -> switchTargets(jump.defaultTarget(), jump.cases());
                    default -> {
                    }
                }
            }
            for (ExceptionCatch handler : code.exceptionHandlers()) {
                targets.add(handler.tryStart());
                targets.add(handler.tryEnd());
                targets.add(handler.handler());
            }
            Value[] locals = new Value[code.findAttribute(Attributes.code()).map(c -> c.maxLocals()).orElse(256)];
            Arrays.setAll(locals, i -> new Value(false));
            int slot = 0;
            for (Value parameter : method.parameters()) {
                locals[slot] = parameter;
                slot += parameter.wide ? 2 : 1;
            }
            frame = new Frame(locals, new ArrayDeque<>());
            runFrom(0);
            while (!pending.isEmpty()) {
                Label label = pending.pop();
                frame = frames.get(label).copy();
                enterTry(label);
                runFrom(positions.get(label) + 1);
            }
        }

        private void switchTargets(Label defaultTarget, List<SwitchCase> cases) {
            targets.add(defaultTarget);
            cases.forEach(c -> targets.add(c.target()));
        }

        private void runFrom(int position) {
            for (int i = position; i < elements.size(); i++) {
                CodeElement element = elements.get(i);
                if (element instanceof LabelTarget label && targets.contains(label.label())) {
                    flowTo(label.label());
                    return;
                }
                if (element instanceof Instruction instruction && !step(instruction, i)) {
                    return;
                }
            }
        }

        private void flowTo(Label label) {
            flowTo(label, frame);
        }

        private void flowTo(Label label, Frame from) {
            Frame to = frames.get(label);
            if (to == null) {
                Value[] locals = new Value[from.locals.length];
                Arrays.setAll(locals, i -> new Value(from.locals[i].wide));
                Deque<Value> stack = new ArrayDeque<>();
                from.stack.forEach(value -> stack.addLast(new Value(value.wide)));
                to = new Frame(locals, stack);
                frames.put(label, to);
                pending.push(label);
            }
            for (int i = 0; i < from.locals.length; i++) {
                to.locals[i].join(from.locals[i]);
            }
            Iterator<Value> values = from.stack.iterator();
            to.stack.forEach(value -> value.join(values.next()));
        }

        private void enterTry(Label label) {
            for (ExceptionCatch handler : code.exceptionHandlers()) {
                if (handler.tryStart().equals(label)) {
                    flowToHandler(handler);
                }
            }
        }

        private void flowToHandler(ExceptionCatch handler) {
            Deque<Value> stack = new ArrayDeque<>();
            stack.push(Value.unknown(TypeKind.REFERENCE, "an exception"));
            flowTo(handler.handler(), new Frame(frame.locals, stack));
        }

        private Value pop() {
            return frame.stack.pop();
        }

        private void push(Value value) {
            frame.stack.push(value);
        }

        /// Returns whether execution can continue with the next instruction.
        private boolean step(Instruction instruction, int position) {
            switch (instruction) {
                case ConstantInstruction constant -> push(constant(constant));
                case LoadInstruction load -> push(frame.locals[load.slot()]);
                case StoreInstruction store -> {
                    frame.locals[store.slot()] = pop();
                    for (ExceptionCatch handler : code.exceptionHandlers()) {
                        if (positions.get(handler.tryStart()) <= position && position < positions.get(handler.tryEnd())) {
                            flowToHandler(handler);
                        }
                    }
                }
                case ArrayLoadInstruction load -> {
                    pop();
                    push(Value.of(load.typeKind()).from(pop()));
                }
                case ArrayStoreInstruction _ -> {
                    Value value = pop();
                    pop();
                    pop().from(value);
                }
                case FieldInstruction field -> field(field);
                case InvokeInstruction invoke -> invoke(invoke);
                case InvokeDynamicInstruction invoke -> invokeDynamic(invoke);
                case NewObjectInstruction _ -> push(new Value(false));
                case NewReferenceArrayInstruction _ -> {
                    pop();
                    push(new Value(false));
                }
                case NewPrimitiveArrayInstruction _ -> {
                    pop();
                    push(new Value(false));
                }
                case NewMultiArrayInstruction array -> {
                    for (int i = 0; i < array.dimensions(); i++) {
                        pop();
                    }
                    push(new Value(false));
                }
                case TypeCheckInstruction check -> {
                    if (check.opcode() == Opcode.INSTANCEOF) {
                        pop();
                        push(Value.unknown(TypeKind.INT, "a number"));
                    }
                }
                case ConvertInstruction convert -> {
                    pop();
                    push(Value.unknown(convert.toType(), "a number"));
                }
                case OperatorInstruction operator -> operator(operator);
                case StackInstruction stack -> stack(stack.opcode());
                case MonitorInstruction _ -> pop();
                case IncrementInstruction _, NopInstruction _ -> {
                }
                case BranchInstruction branch -> {
                    for (int i = 0; i < operands(branch.opcode()); i++) {
                        pop();
                    }
                    flowTo(branch.target());
                    return branch.opcode() != Opcode.GOTO && branch.opcode() != Opcode.GOTO_W;
                }
                case LookupSwitchInstruction jump -> {
                    pop();
                    flowTo(jump.defaultTarget());
                    jump.cases().forEach(c -> flowTo(c.target()));
                    return false;
                }
                case TableSwitchInstruction jump -> {
                    pop();
                    flowTo(jump.defaultTarget());
                    jump.cases().forEach(c -> flowTo(c.target()));
                    return false;
                }
                case ReturnInstruction returns -> {
                    if (returns.opcode() != Opcode.RETURN) {
                        method.returned().from(pop());
                    }
                    return false;
                }
                case ThrowInstruction _ -> {
                    return false;
                }
                default -> throw new IllegalStateException("Unexpected " + instruction + " in " + owner);
            }
            return true;
        }

        private static int operands(Opcode branch) {
            return switch (branch) {
                case GOTO, GOTO_W -> 0;
                case IFEQ, IFNE, IFLT, IFGE, IFGT, IFLE, IFNULL, IFNONNULL -> 1;
                default -> 2;
            };
        }

        private static Value constant(ConstantInstruction constant) {
            if (constant instanceof ConstantInstruction.LoadConstantInstruction load &&
                load.constantEntry() instanceof StringEntry string) {
                return Value.constant(string.stringValue());
            }
            return constant.opcode() == Opcode.ACONST_NULL ?
                    new Value(false) :
                    Value.unknown(constant.typeKind(), "a constant that is not a string");
        }

        private void operator(OperatorInstruction operator) {
            pop();
            switch (operator.opcode()) {
                case ARRAYLENGTH, INEG, LNEG, FNEG, DNEG -> {
                }
                default -> pop();
            }
            TypeKind result = switch (operator.opcode()) {
                case ARRAYLENGTH, LCMP, FCMPL, FCMPG, DCMPL, DCMPG -> TypeKind.INT;
                default -> operator.typeKind();
            };
            push(Value.unknown(result, "a number"));
        }

        private void stack(Opcode opcode) {
            switch (opcode) {
                case POP -> pop();
                case POP2 -> popSlots(2);
                case SWAP -> {
                    Value top = pop();
                    Value below = pop();
                    push(top);
                    push(below);
                }
                case DUP -> duplicate(1, 0);
                case DUP_X1 -> duplicate(1, 1);
                case DUP_X2 -> duplicate(1, 2);
                case DUP2 -> duplicate(2, 0);
                case DUP2_X1 -> duplicate(2, 1);
                case DUP2_X2 -> duplicate(2, 2);
                default -> throw new IllegalStateException("Unexpected " + opcode);
            }
        }

        private void duplicate(int slots, int slotsBelow) {
            List<Value> copied = popSlots(slots);
            List<Value> below = popSlots(slotsBelow);
            copied.reversed().forEach(this::push);
            below.reversed().forEach(this::push);
            copied.reversed().forEach(this::push);
        }

        private List<Value> popSlots(int slots) {
            List<Value> popped = new ArrayList<>();
            for (int left = slots; left > 0; ) {
                Value value = pop();
                popped.add(value);
                left -= value.wide ? 2 : 1;
            }
            return popped;
        }

        private void field(FieldInstruction field) {
            String fieldOwner = field.owner().asInternalName();
            String name = field.name().stringValue();
            TypeKind kind = TypeKind.from(field.typeSymbol());
            switch (field.opcode()) {
                case GETSTATIC -> {
                    Value assigned = fieldOwner.equals(owner) ? method.staticFields().get(name) : null;
                    push(assigned != null ? assigned : bytecode.staticField(fieldOwner, name, kind));
                }
                case PUTSTATIC -> {
                    Value value = pop();
                    if (fieldOwner.equals(owner)) {
                        method.staticFields().merge(name, value, Value::from);
                    }
                }
                case GETFIELD -> {
                    pop();
                    push(Value.unknown(kind, "field " + simpleName(fieldOwner) + "." + name));
                }
                default -> {
                    pop();
                    pop();
                }
            }
        }

        private void invokeDynamic(InvokeDynamicInstruction invoke) {
            List<Value> arguments = popArguments(invoke.typeSymbol());
            Value result = Value.of(TypeKind.from(invoke.typeSymbol().returnType()));
            if (invoke.name().equalsString("makeConcatWithConstants")) {
                StringBuilder template = new StringBuilder();
                Iterator<?> constants = invoke.bootstrapArgs().stream().skip(1).iterator();
                for (char c : ((String) invoke.bootstrapArgs().getFirst()).toCharArray()) {
                    template.append(c == '\2' ? constants.next() : c);
                }
                result.template = template.toString();
                result.templateArguments = arguments;
            } else {
                result.direct.unknown.add("a lambda");
            }
            push(result);
        }

        private List<Value> popArguments(MethodTypeDesc type) {
            List<Value> arguments = new ArrayList<>();
            for (int i = 0; i < type.parameterCount(); i++) {
                arguments.addFirst(pop());
            }
            return arguments;
        }

        private void invoke(InvokeInstruction invoke) {
            MethodTypeDesc type = invoke.typeSymbol();
            String calledOwner = invoke.owner().asInternalName();
            String name = invoke.name().stringValue();
            List<Value> arguments = popArguments(type);
            Value receiver = invoke.opcode() == Opcode.INVOKESTATIC ? null : pop();
            TypeKind kind = TypeKind.from(type.returnType());

            List<Value> all = new ArrayList<>(arguments);
            if (receiver != null) {
                all.addFirst(receiver);
            }
            Call call = new Call(calledOwner, name, invoke.type().stringValue(), all);
            method.calls().add(call);

            Value result = collectionCall(calledOwner, name, type, receiver, arguments, kind);
            if (result == null) {
                result = bytecode.returned(call, kind);
                escape(call, type, receiver);
            }
            if (kind != TypeKind.VOID) {
                push(result);
            }
        }

        /// Returns `null` when the call isn't one whose effect on a collection is known.
        private static Value collectionCall(String owner, String name, MethodTypeDesc type, Value receiver,
                                            List<Value> arguments, TypeKind kind) {
            boolean javaUtil = owner.startsWith("java/util/");
            Value result = Value.of(kind);
            if (receiver == null) {
                if (!(javaUtil || owner.equals("org/openrewrite/internal/ListUtils")) || !FROM_ARGUMENTS.contains(name)) {
                    return null;
                }
                boolean keysAndValues = owner.equals("java/util/Map") && name.equals("of");
                for (int i = 0; i < arguments.size(); i++) {
                    if (!keysAndValues || i % 2 == 1) {
                        result.from(arguments.get(i));
                    }
                }
                return result;
            }
            if (!javaUtil) {
                return null;
            }
            if (MAP_PUT.contains(name)) {
                receiver.from(arguments.getLast());
                return result.from(receiver);
            }
            if (name.equals("putAll")) {
                receiver.from(arguments.getFirst());
                return result;
            }
            if (INTO_RECEIVER.contains(name)) {
                for (int i = 0; i < arguments.size(); i++) {
                    if (!type.parameterType(i).isPrimitive()) {
                        receiver.from(arguments.get(i));
                    }
                }
                return result;
            }
            if (name.equals("getOrDefault")) {
                return result.from(receiver).from(arguments.getLast());
            }
            if (FROM_RECEIVER.contains(name)) {
                return result.from(receiver);
            }
            if (WITHOUT_EFFECT.contains(name)) {
                result.direct.unknown.add("the result of " + simpleName(owner) + "." + name);
                return result;
            }
            return null;
        }

        /// A method that isn't followed can add to the collections it's called on or with.
        private static void escape(Call call, MethodTypeDesc type, Value receiver) {
            String reason = "a collection passed to " + simpleName(call.owner()) + "." + call.name();
            int offset = receiver == null ? 0 : 1;
            for (int i = 0; i < type.parameterCount(); i++) {
                if (type.parameterType(i).descriptorString().startsWith("Ljava/util/")) {
                    call.arguments().get(i + offset).direct.unknown.add(reason);
                }
            }
            if (receiver != null && call.owner().startsWith("java/util/")) {
                receiver.direct.unknown.add(reason);
            }
        }
    }

    private static String simpleName(String internalName) {
        return internalName.substring(internalName.lastIndexOf('/') + 1);
    }
}
