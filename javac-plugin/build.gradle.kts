import java.util.zip.ZipFile

plugins {
    `java-library`
}

java {
    toolchain { languageVersion = JavaLanguageVersion.of(17) }
}

repositories { mavenCentral() }

dependencies {
    implementation(project(":core"))
    implementation(project(":linter"))
    testImplementation(platform("org.junit:junit-bom:5.11.4"))
    testImplementation("org.junit.jupiter:junit-jupiter")
    testImplementation("org.junit.jupiter:junit-jupiter-params")
    testImplementation("com.networknt:json-schema-validator:1.5.6") // validates SARIF output; brings Jackson
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

tasks.jar {
    manifest { attributes("Implementation-Version" to project.version) }
}

/** Single self-contained jar (core + linter + javac-plugin, zero third-party deps) for javac's processor path. */
val embeddedJar by tasks.registering(Jar::class) {
    archiveClassifier = "embedded"
    manifest { attributes("Implementation-Version" to project.version) }
    dependsOn(configurations.runtimeClasspath)
    from(sourceSets.main.get().output)
    from({
        configurations.runtimeClasspath.get().map { if (it.isDirectory) it else zipTree(it) }
    })
    duplicatesStrategy = DuplicatesStrategy.EXCLUDE
}

val embedded by configurations.creating {
    isCanBeConsumed = true
    isCanBeResolved = false
}

artifacts {
    add(embedded.name, embeddedJar)
}

/** Guards the zero-third-party-dependencies invariant of the embedded javac plugin jar. */
val verifyEmbeddedJar by tasks.registering {
    group = "verification"
    description = "Verifies that the embedded javac plugin jar has the service file and no third-party classes."
    val jarFile = embeddedJar.flatMap { it.archiveFile }
    inputs.file(jarFile)
    doLast {
        val file = jarFile.get().asFile
        ZipFile(file).use { zip ->
            val entries =
                zip
                    .entries()
                    .asSequence()
                    .map { it.name }
                    .toList()
            val serviceEntry = "META-INF/services/com.sun.source.util.Plugin"
            if (serviceEntry !in entries) {
                throw GradleException("$file is missing $serviceEntry")
            }
            val unexpected = entries.filterNot { it.startsWith("smartast4j/") || it.startsWith("META-INF/") }
            if (unexpected.isNotEmpty()) {
                throw GradleException(
                    "$file contains unexpected third-party entries: ${unexpected.take(10).joinToString(", ")}",
                )
            }
        }
    }
}

tasks.check {
    dependsOn(verifyEmbeddedJar)
}

tasks.test {
    useJUnitPlatform()
    // Run the analyzer on a newer javac with e.g. -PtestJdk=21
    providers.gradleProperty("testJdk").orNull?.let { v ->
        javaLauncher = javaToolchains.launcherFor { languageVersion = JavaLanguageVersion.of(v.toInt()) }
    }
}
