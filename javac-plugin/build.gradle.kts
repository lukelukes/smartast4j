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

tasks.test {
    useJUnitPlatform()
    // Run the analyzer on a newer javac with e.g. -PtestJdk=21
    providers.gradleProperty("testJdk").orNull?.let { v ->
        javaLauncher = javaToolchains.launcherFor { languageVersion = JavaLanguageVersion.of(v.toInt()) }
    }
}
