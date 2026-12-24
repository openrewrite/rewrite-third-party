<p align="center">
  <a href="https://docs.openrewrite.org">
    <picture>
      <source media="(prefers-color-scheme: dark)" srcset="https://github.com/openrewrite/rewrite/raw/main/doc/logo-oss-dark.svg">
      <source media="(prefers-color-scheme: light)" srcset="https://github.com/openrewrite/rewrite/raw/main/doc/logo-oss-light.svg">
      <img alt="OpenRewrite Logo" src="https://github.com/openrewrite/rewrite/raw/main/doc/logo-oss-light.svg" width='600px'>
    </picture>
  </a>
</p>

<div align="center">
  <h1>rewrite-third-party</h1>
</div>

<div align="center">

<!-- Keep the gap above this line, otherwise they won't render correctly! -->
[![ci](https://codegenomeproject.org/ci/modules/openrewrite/rewrite-third-party/badge.svg)](https://codegenomeproject.org/ci/modules/openrewrite/rewrite-third-party/builds/latest)
[![Apache 2.0](https://img.shields.io/github/license/openrewrite/rewrite-third-party.svg)](https://www.apache.org/licenses/LICENSE-2.0)
[![Revved up by Develocity](https://img.shields.io/badge/Revved%20up%20by-Develocity-06A0CE?logo=Gradle&labelColor=02303A)](https://community.develocity.cloud/scans)
[![Contributing Guide](https://img.shields.io/badge/Contributing-Guide-informational)](https://github.com/openrewrite/.github/blob/main/CONTRIBUTING.md)
</div>

### What is this?

This project implements a [Rewrite module](https://github.com/openrewrite/rewrite) that bundles OpenRewrite recipes maintained by third parties.
These recipes are not maintained by the OpenRewrite team, but are still useful for migrating codebases.

## Updating the inline recipes in rewrite-migrate-java, rewrite-logging-frameworks and rewrite-apache

`InlineMethodCallsRecipeGenerator` turns the `@InlineMe` annotations found in the type tables into an `InlineMethodCalls` recipe list.
Apache Commons has no such annotations, so `DeprecatedDelegationsRecipeGenerator` looks in the sources of each release on Maven Central for deprecated methods that only delegate to their replacement. It puts each one in a recipe for the versions that have that replacement.

The generated YAML is not shipped from here, but copied into the module that owns those recipes: [rewrite-migrate-java](https://github.com/openrewrite/rewrite-migrate-java) for Guava, [rewrite-logging-frameworks](https://github.com/openrewrite/rewrite-logging-frameworks) for Log4j API, and [rewrite-apache](https://github.com/openrewrite/rewrite-apache) for Commons Codec, Lang and Pool.
Claude Code runs the steps below, through to the PRs, with the [`update-inline-recipes`](.claude/skills/update-inline-recipes/SKILL.md) skill.

1. For Guava and Log4j API, refresh the type tables, such that the `+` versions in `recipeDependencies` resolve to the latest releases.
   ```bash
   ./gradlew createTypeTable createTestTypeTable --refresh-dependencies
   ```
   Commit both `src/main/resources/META-INF/rewrite/classpath.tsv.gz` and `src/test/resources/META-INF/rewrite/classpath.tsv.gz`; `parserClasspath` artifacts land in the first, `testParserClasspath` artifacts in the second.
2. Generate the recipes, which prints how many were found for each artifact.
   ```bash
   ./gradlew generateInlineGuavaMethods generateInlineLog4jMethods
   ./gradlew generateInlineCommonsCodecMethods generateInlineCommonsLang3Methods generateInlineCommonsPool2Methods
   ```
   The Commons tasks also print which deprecated methods they left out, and why.
   Each task writes the file under `build/generated/META-INF/rewrite/` with the name it has in its target repository, and a header naming the exact version the method patterns were generated from.
   The next regeneration overwrites the whole file, so put what only one target needs, like a precondition, in a hand-written recipe there that lists the generated one.
3. Copy the generated file into the target repository.
   ```bash
   cp build/generated/META-INF/rewrite/inline-guava-33-methods.yml \
     ../rewrite-migrate-java/src/main/resources/META-INF/rewrite/
   ```
4. There, make sure the type table holds the version named in the header of the generated file. If it doesn't, update `parserClasspath` where it pins a version, and run `./gradlew createTypeTable --refresh-dependencies`, such that the `classpathFromResources` entries resolve against the version the method patterns were generated from.
5. Finish with `./gradlew licenseFormat` to add the license header the generated file lacks, and `./gradlew recipeCsvGenerate` to update the recipe count in `recipes.csv`.

## Contributing

We appreciate all types of contributions. See the [contributing guide](https://github.com/openrewrite/.github/blob/main/CONTRIBUTING.md) for detailed instructions on how to get started.
