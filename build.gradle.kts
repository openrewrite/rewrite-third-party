import com.github.jengelman.gradle.plugins.shadow.tasks.ShadowJar

plugins {
    id("org.openrewrite.build.recipe-library") version "latest.release"
    id("com.gradleup.shadow") version "latest.release"
}

group = "org.openrewrite.recipe"
description = "Third-party maintained OpenRewrite recipes"

// Allow older versions from central given that third party libraries are slower to adopt CGP
repositories {
    maven {
        name = "centralOpenRewrite"
        url = uri("https://repo.maven.apache.org/maven2")
        content {
            includeGroupAndSubgroups("org.openrewrite")
            includeGroupAndSubgroups("io.moderne")
        }
    }
}

tasks.named<JavaCompile>("compileJava") {
    options.release = 17
}

val rewriteVersion = rewriteRecipe.rewriteVersion.get()
dependencies {
    implementation(platform("org.openrewrite:rewrite-bom:$rewriteVersion"))

    implementation("org.openrewrite:rewrite-java")
    implementation("org.openrewrite:rewrite-kotlin")
    implementation("org.openrewrite:rewrite-maven")
    implementation("org.openrewrite:rewrite-gradle")
    implementation("org.openrewrite:rewrite-properties")
    implementation("org.openrewrite:rewrite-yaml")
    implementation("org.openrewrite:rewrite-xml")
    implementation("org.openrewrite.recipe:rewrite-java-dependencies:${rewriteVersion}")
    runtimeOnly("org.openrewrite:rewrite-templating:${rewriteVersion}")
    runtimeOnly("org.openrewrite.recipe:rewrite-migrate-java:${rewriteVersion}")
    // Required by the shaded quarkus-update-recipes, which is not resolved transitively
    runtimeOnly("org.openrewrite.recipe:rewrite-jackson:${rewriteVersion}")
    runtimeOnly("org.openrewrite.recipe:rewrite-quarkus:${rewriteVersion}")
    runtimeOnly("org.hibernate.migration:hibernate-migration-recipes:latest.release")

    // Shaded into the fat jar below. Declared as `provided` (not `runtimeOnly`) so they are
    // published with `<scope>provided</scope>`: bundled here, but not re-resolved as a second
    // standalone copy on a consumer's classpath (which would duplicate their category descriptors).
    // Timefold 2.x requires Java 21
    "provided"("ai.timefold.solver:timefold-solver-migration:1.+") {
        exclude(module = "jakarta.xml.bind-api")
    }
    "provided"("com.oracle.weblogic.rewrite:rewrite-weblogic:latest.release") { isTransitive = false }
//    "provided"("io.liftwizard:liftwizard-rewrite:latest.release") { isTransitive = false }
    // The langfuse update recipe of quarkus-update-recipes calls a recipe from quarkus-ai-telemetry-migration
    "provided"("io.quarkiverse.aitelemetry:quarkus-ai-telemetry-migration:latest.release") { isTransitive = false }
    "provided"("io.quarkus:quarkus-update-recipes:latest.release") { isTransitive = false }
    "provided"("org.apache.camel.upgrade:camel-upgrade-recipes:latest.release") { isTransitive = false }
    "provided"("org.apache.wicket:wicket-migration:latest.release") { isTransitive = false }
    // Pinned to 4.x: axon-migration 5.x ships classes compiled for Java 21 (class file v65)
    "provided"("org.axonframework:axon-migration:4.+") { isTransitive = false }
    "provided"("sh.stubborn:stubborn-contract-migration:latest.release") { isTransitive = false }
    "provided"("software.amazon.awssdk:v2-migration:latest.release")
    "provided"("tech.picnic.error-prone-support:error-prone-contrib:${rewriteVersion}:recipes") {
        exclude(module = "refaster-support")
    }

    testImplementation("org.openrewrite:rewrite-java")
    testImplementation("org.openrewrite:rewrite-test")

    testImplementation("org.openrewrite:rewrite-maven")
    testImplementation("org.openrewrite:rewrite-properties")

    testImplementation("tech.picnic.error-prone-support:error-prone-contrib:${rewriteVersion}:recipes")
    testImplementation("org.openrewrite.gradle.tooling:model:${rewriteVersion}")
    // Finds the deprecated methods that `DeprecatedDelegationsRecipeGenerator` generates recipes for
    testImplementation("org.openrewrite.recipe:rewrite-rewrite:${rewriteVersion}")

    testRuntimeOnly("org.gradle:gradle-tooling-api:latest.release")
}

// Security floors for vulnerable versions pulled in transitively. A constraint's version is `require`,
// which raises a lower requested version but never caps a higher one, so a newer BOM or upstream release
// still wins; `useVersion`/`force` would pin exactly and silently downgrade later fixes.
dependencies {
    val jacksonFloor =
        "CVE-2026-54512 / CVE-2026-54513 (HIGH), CVE-2026-54515 and GHSA-mhm7-754m-9p8w — jackson-databind " +
            "2.17.3 is pulled transitively by timefold-solver-migration and awssdk v2-migration; 2.21.5 " +
            "matches the jackson-bom the rest of the project resolves"
    val httpcore5Floor =
        "CVE-2026-54399 (HIGH) — HTTP/1.1 message-parser memory-exhaustion DoS in Apache HttpComponents " +
            "Core <= 5.4.2; httpcore5-h2 5.4 is pulled transitively by awssdk v2-migration"
    val commonsCodecFloor =
        "CVE-2026-119078 (HIGH) — Blake3 KDF derives identical keys in Apache Commons Codec < 1.23.0; " +
            "1.17.1 is pulled transitively by awssdk v2-migration's apache-client"
    // Repeated for `provided`, which extends nothing and so inherits no `implementation` constraints.
    constraints {
        runtimeOnly("com.google.guava:guava:33.8.0-jre") {
            because("CVE-2026-102554, fixed in Guava 33.7.2")
        }
        implementation("com.fasterxml.jackson.core:jackson-databind:2.21.5") { because(jacksonFloor) }
        implementation("org.apache.httpcomponents.core5:httpcore5:5.4.3") { because(httpcore5Floor) }
        implementation("org.apache.httpcomponents.core5:httpcore5-h2:5.4.3") { because(httpcore5Floor) }
        "provided"("com.fasterxml.jackson.core:jackson-databind:2.21.5") { because(jacksonFloor) }
        "provided"("org.apache.httpcomponents.core5:httpcore5:5.4.3") { because(httpcore5Floor) }
        "provided"("org.apache.httpcomponents.core5:httpcore5-h2:5.4.3") { because(httpcore5Floor) }
        implementation("commons-codec:commons-codec:1.23.0") { because(commonsCodecFloor) }
        "provided"("commons-codec:commons-codec:1.23.0") { because(commonsCodecFloor) }
    }
}

recipeDependencies {
    // error-prone-contrib only has provided dependencies, whereas the platform needs these on the classpath at runtime
    parserClasspath("com.fasterxml.jackson.core:jackson-annotations:2.+")
    parserClasspath("com.fasterxml.jackson.core:jackson-core:2.+")
    parserClasspath("com.fasterxml.jackson.core:jackson-databind:2.+")
    parserClasspath("tools.jackson.core:jackson-core:3.+")
    parserClasspath("tools.jackson.core:jackson-databind:3.+")
    parserClasspath("com.github.ben-manes.caffeine:caffeine:3.+")
    parserClasspath("com.google.errorprone:error_prone_check_api:2.+")
    parserClasspath("com.google.errorprone:error_prone_test_helpers:2.+")
    parserClasspath("com.google.guava:guava:33.+")
    parserClasspath("org.jspecify:jspecify:1.+")
    parserClasspath("org.junit.jupiter:junit-jupiter-api:6.+")
    parserClasspath("org.junit.jupiter:junit-jupiter-params:6.+")
    parserClasspath("org.assertj:assertj-core:3.+")
    parserClasspath("org.mockito:mockito-core:5.+")
    parserClasspath("org.reactivestreams:reactive-streams:1.+")
    parserClasspath("org.springframework:spring-context:6.+")
    parserClasspath("org.springframework:spring-test:7.+")
    parserClasspath("org.springframework:spring-web:7.+")
    parserClasspath("org.springframework:spring-webflux:7.+")
    parserClasspath("org.testng:testng:7.+")
    parserClasspath("org.eclipse.collections:eclipse-collections-api:11.+")
    parserClasspath("org.eclipse.collections:eclipse-collections:11.+")
    parserClasspath("io.micrometer:micrometer-core:1.+")
    parserClasspath("io.projectreactor:reactor-core:3.+")
    parserClasspath("io.projectreactor:reactor-test:3.+")
    parserClasspath("io.projectreactor.addons:reactor-adapter:3.+")
    parserClasspath("io.projectreactor.addons:reactor-extra:3.+")
    parserClasspath("io.reactivex.rxjava2:rxjava:2.+")

    // AWS SDK v2 types the AWS migration recipes' templates and generated shims reference
    parserClasspath("org.apache.httpcomponents:httpclient:4.5.+")
    parserClasspath("org.apache.httpcomponents:httpcore:4.4.+")
    parserClasspath("software.amazon.awssdk:cloudfront:2.+")
    parserClasspath("software.amazon.awssdk:cloudwatch:2.+")
    parserClasspath("software.amazon.awssdk:dynamodb:2.+")
    parserClasspath("software.amazon.awssdk:imds:2.+")
    parserClasspath("software.amazon.awssdk:kinesis:2.+")
    parserClasspath("software.amazon.awssdk:kms:2.+")
    parserClasspath("software.amazon.awssdk:apache-client:2.+")
    parserClasspath("software.amazon.awssdk:auth:2.+")
    parserClasspath("software.amazon.awssdk:aws-core:2.+")
    parserClasspath("software.amazon.awssdk:http-auth-aws:2.+")
    parserClasspath("software.amazon.awssdk:http-auth-spi:2.+")
    parserClasspath("software.amazon.awssdk:http-client-spi:2.+")
    parserClasspath("software.amazon.awssdk:iam-policy-builder:2.+")
    parserClasspath("software.amazon.awssdk:identity-spi:2.+")
    parserClasspath("software.amazon.awssdk:netty-nio-client:2.+")
    parserClasspath("software.amazon.awssdk:profiles:2.+")
    parserClasspath("software.amazon.awssdk:regions:2.+")
    parserClasspath("software.amazon.awssdk:s3:2.+")
    parserClasspath("software.amazon.awssdk:s3-transfer-manager:2.+")
    parserClasspath("software.amazon.awssdk:sdk-core:2.+")
    // Kotlin SNS and SQS request templates
    parserClasspath("software.amazon.awssdk:sns:2.+")
    parserClasspath("software.amazon.awssdk:sqs:2.+")
    parserClasspath("software.amazon.awssdk:sts:2.+")
    parserClasspath("software.amazon.awssdk:utils:2.+")
    parserClasspath("software.amazon.kinesis:amazon-kinesis-client:2.7.+")
    parserClasspath("com.amazonaws:aws-xray-recorder-sdk-aws-sdk-v2:2.15.+")
    parserClasspath("com.amazonaws:aws-encryption-sdk-java:2.4.+")
    testParserClasspath("com.amazonaws:aws-java-sdk-core:1.12.+")
    testParserClasspath("com.amazonaws:aws-java-sdk-sqs:1.12.+")
    testParserClasspath("com.amazonaws:aws-java-sdk-sns:1.12.+")
    testParserClasspath("com.amazonaws:aws-java-sdk-s3:1.12.+")
    testParserClasspath("com.amazonaws:aws-java-sdk-dynamodb:1.12.+")
    testParserClasspath("com.amazonaws:amazon-kinesis-client:1.15.+")
    testParserClasspath("com.amazonaws:amazon-kinesis-producer:0.15.+")
    testParserClasspath("com.amazonaws:aws-java-sdk-cloudfront:1.12.+")
    testParserClasspath("com.amazonaws:aws-java-sdk-cloudwatch:1.12.+")
    testParserClasspath("com.amazonaws:aws-java-sdk-elasticsearch:1.12.+")
    testParserClasspath("com.amazonaws:aws-java-sdk-kinesis:1.12.+")
    testParserClasspath("com.amazonaws:aws-java-sdk-ses:1.12.+")
    testParserClasspath("com.amazonaws:aws-java-sdk-sts:1.12.+")
    testParserClasspath("com.amazonaws:aws-java-sdk-kms:1.12.+")
    testParserClasspath("com.amazonaws:aws-lambda-java-core:1.2.+")
    testParserClasspath("com.amazonaws:aws-lambda-java-events:2.2.+")
    testParserClasspath("com.amazonaws:aws-xray-recorder-sdk-aws-sdk:2.15.+")
    testParserClasspath("com.amazonaws:aws-xray-recorder-sdk-core:2.15.+")

    // `@InlineMe` methods defined in log4j-api, only generated here, not used directly
    testParserClasspath("org.apache.logging.log4j:log4j-api:2.+")

    // AllegroGraph client 3.0 and the RDF4J 2.4 and Jena 3.3 it builds against
    testParserClasspath("com.franz:agraph-java-client:3.0.0")
    testParserClasspath("org.eclipse.rdf4j:rdf4j-model:2.4.0")
    testParserClasspath("org.eclipse.rdf4j:rdf4j-query:2.4.0")
    testParserClasspath("org.eclipse.rdf4j:rdf4j-repository-api:2.4.0")
    testParserClasspath("org.eclipse.rdf4j:rdf4j-util:2.4.0")
    testParserClasspath("org.apache.jena:jena-core:3.3.0")
}

tasks.jar {
    enabled = false
}

// ./gradlew shadowJar
tasks.withType<ShadowJar> {
    archiveClassifier.set("")
    // The shaded recipe libraries are `provided`, so they sit on compileClasspath (not runtimeClasspath).
    configurations = listOf(project.configurations.getByName("compileClasspath"))
    dependencies {
        include(dependency("ai.timefold.solver:timefold-solver-migration"))
        include(dependency("com.oracle.weblogic.rewrite:rewrite-weblogic"))
//        include(dependency("io.liftwizard:liftwizard-rewrite"))
        include(dependency("io.quarkiverse.aitelemetry:quarkus-ai-telemetry-migration"))
        include(dependency("io.quarkus:quarkus-update-recipes:.*"))
        include(dependency("org.apache.camel.upgrade:camel-upgrade-recipes"))
        include(dependency("org.apache.wicket:wicket-migration"))
        include(dependency("org.axonframework:axon-migration"))
        include(dependency("sh.stubborn:stubborn-contract-migration"))
        // v2-migration's recipe classes reference its supporting modules (utils, sdk-core, auth,
        // aws-core, http-client-spi, regions). Since these deps are `provided` (not runtimeOnly),
        // they no longer reach consumers transitively, so they must be shaded in too.
        include(dependency("software.amazon.awssdk:.*"))
        include(dependency("tech.picnic.error-prone-support:error-prone-contrib"))
    }
    // Only include eclipse-collections content from liftwizard-rewrite
//    exclude {
//        it.path.startsWith("io/liftwizard/") &&
//            !it.path.startsWith("io/liftwizard/rewrite/eclipse/collections/")
//    }
//    exclude("META-INF/rewrite/assertj.yml")
//    exclude("META-INF/rewrite/bestpractices.yml")
//    exclude("META-INF/rewrite/common-static-analysis.yml")
//    exclude("META-INF/rewrite/license.yml")
//    exclude("META-INF/rewrite/logging.yml")
//    exclude("META-INF/rewrite/static-analysis.yml")
//    exclude("META-INF/rewrite/testing-frameworks.yml")
    // Redeclares existing Quarkus and OpenRewrite recipes
    exclude("**/ToLatest9.yml")
    relocate("quarkus-updates", "META-INF.rewrite")
    // Amazon SDK v2 migration recipe contains some scripts
    exclude("generate-recipes")
    exclude("scripts/")
    exclude("v1-v2-service-mapping-diffs.csv")
}

// Tests see the Quarkus update recipes where the shadow jar relocates them, so they load like they do for consumers
val relocatedQuarkusUpdates = tasks.register<Sync>("relocatedQuarkusUpdates") {
    from({
        configurations.getByName("compileClasspath")
            .filter { it.name.startsWith("quarkus-update-recipes-") }
            .map { zipTree(it) }
    }) {
        include("quarkus-updates/**")
        eachFile { path = path.replaceFirst("quarkus-updates/", "META-INF/rewrite/") }
        includeEmptyDirs = false
    }
    into(layout.buildDirectory.dir("relocated-quarkus-updates"))
}
sourceSets.test {
    runtimeClasspath += files(relocatedQuarkusUpdates)
}

tasks {
    val generateQuarkusAggregation = register<JavaExec>("generateQuarkusAggregation") {
        group = "generate"
        description = "Generate Quarkus migration aggregation Recipes."
        mainClass = "org.openrewrite.recipe.quarkus.internal.AggregateQuarkusUpdates"
        classpath = sourceSets.getByName("test").runtimeClasspath
        args(
            "quarkus-updates/recipes/src/main/resources/quarkus-updates",
            "src/main/resources/META-INF/rewrite/quarkus-consolidated.yml"
        )
        finalizedBy("licenseFormat")
    }
    val generatePicnicAggregation = register<JavaExec>("generatePicnicAggregation") {
        group = "generate"
        description = "Generate Picnic Refaster rules aggregation recipe from the error-prone-contrib jar."
        mainClass = "org.openrewrite.recipe.picnic.internal.GeneratePicnicAggregation"
        classpath = sourceSets.getByName("test").runtimeClasspath
        args("src/main/resources/META-INF/rewrite/picnic.yml")
        finalizedBy("licenseFormat")
    }
    // The generated recipes are not shipped from here, but copied into rewrite-migrate-java, rewrite-logging-frameworks and rewrite-apache
    val inlineMethodsOutputDir = "build/generated/META-INF/rewrite"
    val generateInlineGuavaMethods = register<JavaExec>("generateInlineGuavaMethods") {
        group = "generate"
        description = "Generate `InlineMethodCalls` recipes for `@InlineMe` methods in Guava."
        mainClass = "org.openrewrite.java.internal.parser.InlineMethodCallsRecipeGenerator"
        classpath = sourceSets.getByName("test").runtimeClasspath
        args("guava", "$inlineMethodsOutputDir/inline-guava-33-methods.yml")
    }
    val generateInlineLog4jMethods = register<JavaExec>("generateInlineLog4jMethods") {
        group = "generate"
        description = "Generate `InlineMethodCalls` recipes for `@InlineMe` methods in Log4j API."
        mainClass = "org.openrewrite.java.internal.parser.InlineMethodCallsRecipeGenerator"
        classpath = sourceSets.getByName("test").runtimeClasspath
        args("log4j-api", "$inlineMethodsOutputDir/inline-log4j-api-methods.yml")
    }
    mapOf(
        "Codec" to "commons-codec:commons-codec:1",
        "Lang3" to "org.apache.commons:commons-lang3:3",
        "Pool2" to "org.apache.commons:commons-pool2:2",
    ).forEach { (name, library) ->
        register<JavaExec>("generateInlineCommons${name}Methods") {
            group = "generate"
            description = "Generate `InlineMethodCalls` recipes for deprecated methods in Commons $name that delegate to their replacement."
            mainClass = "org.openrewrite.java.internal.parser.DeprecatedDelegationsRecipeGenerator"
            classpath = sourceSets.getByName("test").runtimeClasspath
            args(
                library,
                "org.openrewrite.apache.commons.${name.lowercase()}.InlineDeprecatedMethods",
                "$inlineMethodsOutputDir/inline-commons-${name.lowercase()}-methods.yml"
            )
        }
    }
}
