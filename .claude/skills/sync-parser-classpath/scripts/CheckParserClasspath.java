import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.CodeElement;
import java.lang.classfile.MethodModel;
import java.lang.classfile.constantpool.StringEntry;
import java.lang.classfile.instruction.ArrayStoreInstruction;
import java.lang.classfile.instruction.ConstantInstruction;
import java.lang.classfile.instruction.InvokeInstruction;
import java.lang.classfile.instruction.NewReferenceArrayInstruction;
import java.lang.classfile.instruction.StackInstruction;
import java.lang.classfile.Instruction;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.SortedSet;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.BiConsumer;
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
/// Usage: `java CheckParserClasspath.java [--type-table <classpath.tsv.gz>] <jar or class directory>...`
///
/// Without `--type-table`, the type table is the `META-INF/rewrite/classpath.tsv.gz` of the first jar.
/// Exits with 1 when a recipe asks for an artifact the type table doesn't have.
public class CheckParserClasspath {
    private static final String METHOD = "classpathFromResources";
    private static final String TYPE_TABLE = "META-INF/rewrite/classpath.tsv.gz";

    private final Map<String, SortedSet<String>> requested = new TreeMap<>();
    private final SortedSet<String> notConstant = new TreeSet<>();

    public static void main(String[] args) throws IOException {
        List<String> sources = new ArrayList<>(List.of(args));
        Path typeTable = null;
        if (sources.size() > 1 && sources.getFirst().equals("--type-table")) {
            typeTable = Path.of(sources.get(1));
            sources = sources.subList(2, sources.size());
        }
        if (sources.isEmpty()) {
            System.err.println("Usage: java CheckParserClasspath.java [--type-table <classpath.tsv.gz>] <jar or class directory>...");
            System.exit(2);
        }

        List<String> available = artifacts(typeTable != null ? Files.readAllBytes(typeTable) : typeTableOf(Path.of(sources.getFirst())));
        CheckParserClasspath check = new CheckParserClasspath();
        for (String source : sources) {
            check.scan(Path.of(source));
        }
        System.exit(check.report(available) ? 0 : 1);
    }

    private static byte[] typeTableOf(Path jar) throws IOException {
        try (ZipFile zip = new ZipFile(jar.toFile())) {
            ZipEntry entry = zip.getEntry(TYPE_TABLE);
            if (entry == null) {
                throw new IllegalArgumentException(jar + " has no " + TYPE_TABLE + "; pass --type-table");
            }
            return zip.getInputStream(entry).readAllBytes();
        }
    }

    private static List<String> artifacts(byte[] typeTable) throws IOException {
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(
                    new GZIPInputStream(new ByteArrayInputStream(typeTable)), UTF_8))) {
            return reader.lines()
                   .skip(1)
                   .map(line -> line.split("\t", 4))
                   .filter(columns -> columns.length > 2)
                   .map(columns -> columns[1] + "-" + columns[2])
                   .distinct()
                   .sorted()
                   .toList();
        }
    }

    private void scan(Path source) throws IOException {
        if (Files.isDirectory(source)) {
            try (Stream<Path> files = Files.walk(source)) {
                for (Path file : files.filter(f -> f.toString().endsWith(".class")).toList()) {
                    scanClass(Files.readAllBytes(file));
                }
            }
            return;
        }
        try (ZipFile zip = new ZipFile(source.toFile())) {
            for (ZipEntry entry : Collections.list(zip.entries())) {
                if (entry.getName().endsWith(".class") && !entry.getName().startsWith("META-INF/versions/")) {
                    scanClass(zip.getInputStream(entry).readAllBytes());
                }
            }
        }
    }

    private void scanClass(byte[] bytes) {
        if (!new String(bytes, ISO_8859_1).contains(METHOD)) {
            return;
        }
        ClassModel classModel = ClassFile.of().parse(bytes);
        String className = classModel.thisClass().asInternalName().replace('/', '.');
        for (MethodModel method : classModel.methods()) {
            method.code().ifPresent(code -> scanCode(code.elementList(), (names, constant) -> {
                if (constant) {
                    names.forEach(name -> requested.computeIfAbsent(name, k -> new TreeSet<>()).add(className));
                } else {
                    notConstant.add(className);
                }
            }));
        }
    }

    /// Finds the calls whose names are a `String[]` built from constants right before the call, as `javac` and
    /// `kotlinc` compile `classpathFromResources(ctx, "a", "b")`.
    private static void scanCode(List<CodeElement> code, BiConsumer<List<String>, Boolean> call) {
        List<String> names = null;
        for (CodeElement element : code) {
            if (!(element instanceof Instruction instruction)) {
                continue;
            }
            if (instruction instanceof NewReferenceArrayInstruction array &&
                   array.componentType().asInternalName().equals("java/lang/String")) {
                names = new ArrayList<>();
            } else if (instruction instanceof InvokeInstruction invoke && invoke.name().equalsString(METHOD)) {
                call.accept(names == null ? List.of() : names, names != null && !names.isEmpty());
                names = null;
            } else if (names != null && fillsArray(instruction)) {
                if (instruction instanceof ConstantInstruction.LoadConstantInstruction load &&
                       load.constantEntry() instanceof StringEntry string) {
                    names.add(string.stringValue());
                }
            } else {
                names = null;
            }
        }
    }

    private static boolean fillsArray(Instruction instruction) {
        return instruction instanceof ConstantInstruction ||
               instruction instanceof StackInstruction ||
               instruction instanceof ArrayStoreInstruction;
    }

    private boolean report(List<String> available) {
        notConstant.forEach(className -> System.out.println("not a constant, check by hand: " + className));
        SortedSet<String> present = new TreeSet<>();
        Map<String, SortedSet<String>> missing = new TreeMap<>();
        requested.forEach((name, classes) -> {
            Pattern prefix = Pattern.compile(name + ".*");
            if (available.stream().anyMatch(artifact -> prefix.matcher(artifact).matches())) {
                present.add(name);
            } else {
                missing.put(name, classes);
            }
        });
        System.out.printf("type table: %d artifacts; requested and present: %s%n",
               available.size(), present.isEmpty() ? "none" : String.join(", ", present));
        missing.forEach((name, classes) -> System.out.printf("MISSING %s (%d classes), e.g. %s%n",
               name, classes.size(), classes.first()));
        return missing.isEmpty();
    }
}
