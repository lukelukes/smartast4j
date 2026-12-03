plugins {
    application
}

java {
    toolchain { languageVersion = JavaLanguageVersion.of(17) }
}

repositories { mavenCentral() }

dependencies {
    implementation(project(":core"))
    implementation(project(":linter"))
    implementation("info.picocli:picocli:4.7.7")
    annotationProcessor("info.picocli:picocli-codegen:4.7.7")
    implementation("org.jline:jline-terminal:3.29.0")

    testImplementation(platform("org.junit:junit-bom:5.11.4"))
    testImplementation("org.junit.jupiter:junit-jupiter")
    testImplementation("org.junit.jupiter:junit-jupiter-params")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

application {
    applicationName = "smartast4j"
    mainClass = "smartast4j.cli.Main"
}

tasks.withType<JavaCompile>().configureEach {
    options.compilerArgs.add("-Aproject=${project.group}/${project.name}")
}

val generateVersionProperties by tasks.registering {
    val versionValue = project.version.toString()
    val outputDir = layout.buildDirectory.dir("generated/resources/version")
    inputs.property("version", versionValue)
    outputs.dir(outputDir)
    doLast {
        val file = outputDir.get().file("smartast4j-cli.properties").asFile
        file.parentFile.mkdirs()
        file.writeText("version=$versionValue\n")
    }
}

sourceSets.main {
    resources.srcDir(generateVersionProperties)
}

tasks.jar {
    manifest {
        attributes(
            "Implementation-Version" to project.version,
            "Main-Class" to "smartast4j.cli.Main",
        )
    }
}

tasks.test {
    useJUnitPlatform()
}
