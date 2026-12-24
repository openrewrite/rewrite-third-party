---
name: sync-parser-classpath
description: Check that every `classpathFromResources` artifact the recipes shipped from this repository ask for (its own recipes, error-prone-contrib's Refaster recipes and the other shaded recipe jars) is in `src/main/resources/META-INF/rewrite/classpath.tsv.gz`, and add the missing ones to `parserClasspath`. Use after bumping error-prone-support or another shaded recipe library, when a recipe fails with "Unable to find classpath resource dependencies beginning with", or when asked to check or sync the parser classpath or type table.
---

# Keep the parser classpath in sync with the recipes

A template built with `JavaParser.fromJavaVersion().classpathFromResources(ctx, "junit-jupiter-api-6")` looks that name up in the type tables on the classpath. The name matches as a regular expression prefix of an entry's `<artifactId>-<version>`. When no entry matches, the template throws `IllegalArgumentException: Unable to find classpath resource dependencies beginning with ...`. That only happens the first time a recipe needs the template, so tests and most runs don't notice it.

The shadow jar ships one type table: this repository's. The type tables of the shaded recipe jars, such as quarkus-update-recipes, are dropped. So this repository's `parserClasspath` has to cover every name that any shipped recipe asks for.

The names move without anyone editing them here. rewrite-templating generates error-prone-contrib's Refaster recipes with `-Arewrite.javaParserClasspathFrom=resources`. Each template gets the artifact and major version of the jars error-prone-support compiled it against. When error-prone-support moves to JUnit 6 or Spring 7, its recipes start asking for `junit-jupiter-api-6` and `spring-test-7`.

## 1. Build the shadow jar and check it

Run everything from the root of rewrite-third-party.

```bash
scripts=.claude/skills/sync-parser-classpath/scripts
./gradlew shadowJar
runtime=$(./gradlew -q --init-script $scripts/runtime-classpath.init.gradle printRuntimeClasspath | tail -1)
java $scripts/CheckParserClasspath.java --runtime-classpath "$runtime" build/libs/rewrite-third-party-*.jar
```

`java` runs the checker straight from source, and needs JDK 24 or later for the `java.lang.classfile` API. It reads the jar's own `META-INF/rewrite/classpath.tsv.gz` and traces the names that reach each `classpathFromResources` call through the bytecode: string concatenation, static final fields, `java.util` collections, helper methods, and the arguments callers pass for a parameter. It prints:

- `MISSING <name> (<n> classes), e.g. <class>`: a name that no entry matches. It exits with 1 when there is one. `<?>` stands for a part only known at runtime.
- `partly known, check by hand: <name> matches <artifacts>`: a name with such a part, as in `jackson-dataformat-<?>-2`. Something matches it, but read the source for the values the part can take, and check each.
- `not traced, check by hand: <class> (<why>)`: a call that may ask for more names than the checker found. Read the source and check those against the table yourself.
- `requested and present`: the names that do match. A `parserClasspath` entry whose artifact appears neither here nor among the names checked by hand serves no shipped recipe.
- `only in a runtime dependency's type table`: names this repository's table lacks, but a dependency such as rewrite-jackson provides. `TypeTable` reads every type table on the classpath, so these need no entry here.

## 2. Add the missing artifacts

Each name is `<artifactId>-<major>`, sometimes without the major. Find the group in the pom of the library whose recipe asks for it, for example error-prone-support's for its Refaster recipes. Then add an entry under `recipeDependencies` in `build.gradle.kts`:

```kotlin
parserClasspath("org.junit.jupiter:junit-jupiter-api:6.+")
```

- Every entry resolves on its own and without its dependencies. Two majors of one artifact can sit side by side, and a template only gets the jars it names.
- Replace an older major only when no shipped recipe still asks for it, per step 1 and the names you checked by hand.
- Jackson 3 lives in group `tools.jackson.core`, not `com.fasterxml.jackson.core`.

## 3. Regenerate the type table

```bash
table=src/main/resources/META-INF/rewrite/classpath.tsv.gz
gzcat "$table" | awk -F'\t' 'NR > 1 { print $1 ":" $2 ":" $3 }' | sort -u > /tmp/type-table-before.txt
./gradlew createTypeTable
gzcat "$table" | awk -F'\t' 'NR > 1 { print $1 ":" $2 ":" $3 }' | sort -u | diff /tmp/type-table-before.txt -
```

`createTypeTable` resolves every `+` version again, so versions you didn't touch can move as well. Dependencies resolve through the codegenome proxy, which can serve a backpatched build such as `6.2.19.1-backpatch-00010`. List every version that moved in the PR body, and call out backpatched ones so a reviewer can decide whether to pin.

## 4. Check again and test

Rebuild the shadow jar and run step 1 again. It should print no `MISSING` line and exit with 0. Then run `./gradlew test`.

## 5. Open the PR

Commit `build.gradle.kts` and the type table together. In the body:

- Name the library upgrade that moved the names, and list each added or replaced entry with the recipes that asked for it, taken from the checker's output.
- List the versions that moved in the type table.
- Say that the checker now exits with 0, and which tests ran.
