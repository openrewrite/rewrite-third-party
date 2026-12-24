---
name: update-inline-recipes
description: Regenerate the `InlineMethodCalls` recipes for Guava, Log4j API and Apache Commons (Codec, Lang, Pool), then open PRs that push them to rewrite-migrate-java, rewrite-logging-frameworks and rewrite-apache. Use when asked to update, regenerate, refresh or push the inline (or `@InlineMe`) recipes, or after a new release of Guava, log4j-api, commons-codec, commons-lang3 or commons-pool2.
---

# Update the generated inline recipes

`InlineMethodCallsRecipeGenerator` turns the `@InlineMe` annotations in this repository's type tables into `InlineMethodCalls` recipes. Apache Commons has no such annotations, so `DeprecatedDelegationsRecipeGenerator` runs `FindDeprecatedMethodDelegations` from rewrite-rewrite over the sources of each release on Maven Central instead. Either way, the YAML ships from the repositories that own those libraries. Run this after a new release of one of them, and land the results through PRs.

| Artifact | Gradle task | Target repository |
|---|---|---|
| `com.google.guava:guava` | `generateInlineGuavaMethods` | openrewrite/rewrite-migrate-java |
| `org.apache.logging.log4j:log4j-api` | `generateInlineLog4jMethods` | openrewrite/rewrite-logging-frameworks |
| `commons-codec:commons-codec` | `generateInlineCommonsCodecMethods` | openrewrite/rewrite-apache |
| `org.apache.commons:commons-lang3` | `generateInlineCommonsLang3Methods` | openrewrite/rewrite-apache |
| `org.apache.commons:commons-pool2` | `generateInlineCommonsPool2Methods` | openrewrite/rewrite-apache |

Each task writes a file to `build/generated/META-INF/rewrite/`, named as it is under `src/main/resources/META-INF/rewrite/` in its target. The generated file is the whole recipe and gets overwritten on every run. Anything only one target needs, such as the guard that keeps the Log4j replacements away from modules on log4j-api older than 2.18, belongs in a hand-written recipe in that target that lists the generated one. In rewrite-apache those are the `ReplaceDeprecatedMethods` recipes for Lang and Pool, which add the replacements the generator can't find because the deprecated method does more than delegate, or delegates to a method that is deprecated as well.

One run produces up to four PRs: one per target whose recipes changed, and the refreshed type tables here when it opens a target PR.

## 1. Branch from a fresh `main`

Run everything from the root of rewrite-third-party. If the working tree has uncommitted changes, stop and ask the user what to do with them instead of stashing them.

```bash
branch="inline-recipes/$(date -u +%Y-%m-%d)"
git fetch origin main
git switch -c "$branch" origin/main
for repo in rewrite-migrate-java rewrite-logging-frameworks rewrite-apache; do
  rm -rf "build/$repo"
  gh repo clone "openrewrite/$repo" "build/$repo" -- --depth 1
  git -C "build/$repo" switch -c "$branch"
done
```

## 2. Refresh the type tables here and generate

```bash
./gradlew createTypeTable createTestTypeTable --refresh-dependencies
./gradlew generateInlineGuavaMethods generateInlineLog4jMethods
./gradlew generateInlineCommonsCodecMethods generateInlineCommonsLang3Methods generateInlineCommonsPool2Methods
```

`guava` lands in `src/main/resources/META-INF/rewrite/classpath.tsv.gz`, and `log4j-api` in `src/test/resources/META-INF/rewrite/classpath.tsv.gz`. Both are declared with `+` versions, and the header of each generated file names the version it came from. Compare that with the latest release on Maven Central (`https://repo1.maven.org/maven2/com/google/guava/guava/maven-metadata.xml`, and the same for `org/apache/logging/log4j/log4j-api`). Dependencies resolve through the codegenome proxy, which can lag Central by a day or more after a release, even with `--refresh-dependencies`. If the header is behind Central, say so and ask whether to wait.

The Commons tasks don't use the type tables: they download every release from Maven Central until none of the replacements are left, and cache them in `build/inline-delegations/`. Read what they print:

- `Left out ...: <compiler message>` names a deprecated method whose replacement doesn't compile for callers, or is deprecated as well. Most are correct. When a new one has a replacement that callers can use, add it to the hand-written recipe in rewrite-apache.
- `Left out ...: does not have a type for each of ...` means the resolved rewrite version doesn't have openrewrite/rewrite#10677 yet, so the method pattern lost its type variables. Regenerating with that version would drop entries such as `ObjectUtils defaultIfNull(*, *)`, so wait for a newer one.

A type table whose artifacts and versions didn't move can still come out with its classes in a different order. Compare `gzcat <table> | awk -F'\t' 'NR > 1 { print $1 ":" $2 ":" $3 }' | sort -u` before and after, and `git checkout` a table whose list is unchanged, rather than committing the reordering.

## 3. Copy the recipes into each target and update its license header and `recipes.csv`

```bash
for repo in rewrite-migrate-java rewrite-logging-frameworks rewrite-apache; do
  case $repo in
    rewrite-migrate-java) files='inline-guava-33-methods.yml' ;;
    rewrite-logging-frameworks) files='inline-log4j-api-methods.yml' ;;
    rewrite-apache) files='inline-commons-*-methods.yml' ;;
  esac
  find build/generated/META-INF/rewrite -name "$files" -exec cp {} "build/$repo/src/main/resources/META-INF/rewrite/" \;
  (cd "build/$repo" && ./gradlew licenseFormat && ./gradlew recipeCsvGenerate)
done
```

Run the two tasks in separate invocations: Gradle refuses to run them together, because `licenseFormat` reads the `recipes.csv` that `recipeCsvGenerate` writes. `licenseFormat` adds the license header the generated file lacks, writing the current year, so the copyright line changes in the first run of each year. `recipeCsvGenerate` updates the recipe's display name, description and recipe count in `recipes.csv`. It also refreshes the recipe counts of unrelated recipes whose upstream dependencies changed. Keep only the rows of the generated recipes, and of the recipes in the target that list them, so the PR stays about these recipes. Then read `git -C build/<repo> diff` for each target:

- The generator sorts entries by method pattern, so a file that was never sorted gets reordered by its first regeneration. Compare the entries as sets to see what really changed, for example with `diff <(git -C build/<repo> show HEAD:<path> | grep methodPattern | sort) <(grep methodPattern build/<repo>/<path> | sort)`.
- Anything else that disappears is a hand edit made in the generated file since the last regeneration. If every target needs it, move it into the generator here, then regenerate and copy again. If only this target needs it, move it into a hand-written recipe in the target that lists the generated one. Either way, the next run won't drop it again.

If only the year changed, `git -C build/<repo> checkout .` and skip that target. Rerun `licenseFormat` and `recipeCsvGenerate` after any copy made later, such as after a generator fix.

## 4. Bring each target's classpath to the generated version

The `classpathFromResources` entries resolve against the target's own type table, which must hold the version the recipes were generated from.

- **rewrite-migrate-java** pins `parserClasspath("com.google.guava:guava:<version>")` in `build.gradle.kts`. Bump it to the version in the generated header, then run `./gradlew createTypeTable --refresh-dependencies`.
- **rewrite-logging-frameworks** declares `parserClasspath("org.apache.logging.log4j:log4j-api:2.+")`. Run `./gradlew createTypeTable --refresh-dependencies` only when its type table doesn't already hold the generated version. Check with `gzcat src/main/resources/META-INF/rewrite/classpath.tsv.gz | awk -F'\t' 'NR > 1 { print $2 ":" $3 }' | sort -u | grep '^log4j-api:'`.
- **rewrite-apache** declares all three as `1.+`, `2.+` or `3.+`. Do the same as for rewrite-logging-frameworks, with `grep -E '^commons-(codec|lang3|pool2):'`.

`--refresh-dependencies` also moves the target's other `+` and `latest.release` dependencies. List each version that moved in the PR body.

## 5. Test each target

Run the target's test class for these recipes: `./gradlew test --tests com.google.guava.InlineGuavaMethodsTest` in rewrite-migrate-java, `./gradlew test --tests org.openrewrite.java.logging.log4j.InlineLog4jApiMethodsTest` in rewrite-logging-frameworks, and `./gradlew test --tests '*.ReplaceDeprecatedMethodsTest' --tests '*.InlineDeprecatedMethodsTest'` in rewrite-apache.

Add a test case for every new entry that shows it fires on a realistic call site. A generated pattern can be valid YAML yet never match, as the `<constructor>` and type-variable patterns did before the generator learned them. If an entry can't be made to match, fix the generator here and regenerate, rather than editing the entry in the target.

## 6. Open the PRs

Open the type table PR here when you open a target PR or changed the generator in step 3, and `git status` shows changes outside `build/`. When no target's recipes changed, a type table refresh alone isn't worth a PR, even when `createTypeTable` moved other versions: discard it with `git checkout .`.

```bash
git add src/main/resources/META-INF/rewrite/classpath.tsv.gz src/test/resources/META-INF/rewrite/classpath.tsv.gz  # only those with moved versions
git commit -m "Refresh type tables for the generated inline recipes"
git push -u origin HEAD
gh pr create --base main --title "Refresh type tables for the generated inline recipes" --body-file <file>
```

Then open one PR per changed target, from its clone under `build/`. Pass `--head`, as `gh` doesn't always see the branch a shallow clone just pushed:

```bash
cd build/rewrite-migrate-java
git add -A
git commit -m "Update inline Guava recipes for Guava <version>"
git push -u origin HEAD
gh pr create --base main --head "$branch" --title "Update inline Guava recipes for Guava <version>" --body-file <file>
```

For rewrite-logging-frameworks, use the title `Update inline Log4j API recipes for log4j-api <version>`. For rewrite-apache, use `Update inline Commons recipes for <artifact> <version>`, naming each library that had a new release.

Write each body to a file. Lead with the release that prompted the update, linking its release notes. Then list the entries that were added or removed, any hand edit you moved out of the generated file, and the other dependency versions the type table refresh moved. End with the tests you ran, and name the test that covers each new entry.

Then enable auto-merge on each PR with `gh pr merge <url> --auto --squash`, so it merges once its required checks pass. Leave it off when a new entry has no test that shows it fires, and say so in the body.

Finish by switching rewrite-third-party back to the branch you started on, and report each PR URL, or say which targets were skipped and why.
