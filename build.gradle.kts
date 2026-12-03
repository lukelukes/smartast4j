import java.nio.file.Files
import java.util.Properties

plugins {
    id("com.diffplug.spotless") version "8.12.0"
}

repositories {
    mavenCentral()
}

spotless {
    java {
        target("*/src/**/*.java")
        removeUnusedImports()
        palantirJavaFormat()
        importOrder("", "javax|java", "\\#")
        formatAnnotations()
    }
    kotlinGradle {
        target("*.gradle.kts", "*/*.gradle.kts")
        ktlint()
    }
}

allprojects {
    group = "smartast4j"
    version = "0.1.0"

    tasks.withType<AbstractArchiveTask>().configureEach {
        isPreserveFileTimestamps = false
        isReproducibleFileOrder = true
    }
}

/** Runs smartast4j's javac plugin against core + linter + javac-plugin itself. */
val dogfood by tasks.registering(JavaCompile::class) {
    group = "verification"
    description = "Runs the smartast4j javac plugin against core, linter, and javac-plugin."

    val embeddedJar = project(":javac-plugin").tasks.named<Jar>("embeddedJar")
    val reportFile = layout.buildDirectory.file("reports/smartast4j/dogfood.txt")
    val sarifFile = layout.buildDirectory.file("reports/smartast4j/dogfood.sarif")
    val configFile = layout.buildDirectory.file("dogfood/config.properties")
    val resourceDir = layout.projectDirectory.dir("javac-plugin/src/main/resources")
    val baseDir = layout.projectDirectory

    dependsOn(embeddedJar)
    source(
        fileTree("core/src/main/java"),
        fileTree("linter/src/main/java"),
        fileTree("javac-plugin/src/main/java"),
    )
    classpath = files()
    destinationDirectory.set(layout.buildDirectory.dir("dogfood/classes"))
    sourceCompatibility = "17"
    targetCompatibility = "17"
    options.release.set(17)
    options.isIncremental = false
    options.annotationProcessorPath = files(embeddedJar.flatMap { it.archiveFile })

    inputs.dir(resourceDir).withPropertyName("smartast4jResourceDir").withPathSensitivity(PathSensitivity.RELATIVE)
    outputs.file(reportFile).withPropertyName("smartast4jReport")
    outputs.file(sarifFile).withPropertyName("smartast4jSarifReport")

    options.compilerArgumentProviders.add(
        CommandLineArgumentProvider {
            val props =
                Properties().apply {
                    setProperty("resourceDirs", resourceDir.asFile.absolutePath)
                    setProperty("report", reportFile.get().asFile.absolutePath)
                    setProperty("sarifReport", sarifFile.get().asFile.absolutePath)
                    setProperty("reportBaseDir", baseDir.asFile.absolutePath)
                }
            val cfg = configFile.get().asFile
            Files.createDirectories(cfg.parentFile.toPath())
            Files.newBufferedWriter(cfg.toPath()).use { props.store(it, "smartast4j dogfood config") }
            listOf(
                "-Xplugin:SmartAst4j config=${cfg.toURI()}",
                "-XDshould-stop.ifNoError=FLOW",
            )
        },
    )

    val failOnFindings = providers.gradleProperty("dogfoodFailOnFindings").map { it.toBoolean() }.orElse(false)
    inputs.property("dogfoodFailOnFindings", failOnFindings)

    doFirst {
        Files.deleteIfExists(reportFile.get().asFile.toPath())
        Files.deleteIfExists(sarifFile.get().asFile.toPath())
    }
    doLast {
        val report = reportFile.get().asFile
        val sarif = sarifFile.get().asFile
        if (!report.isFile || !sarif.isFile) {
            throw GradleException("dogfood: smartast4j did not write reports ($report, $sarif)")
        }
        val findings = report.readLines().filter { it.isNotBlank() }
        if (findings.isEmpty()) {
            logger.lifecycle("dogfood: no unused declarations")
            return@doLast
        }
        val msg =
            "dogfood: smartast4j found ${findings.size} unused declaration(s):\n" +
                findings.joinToString("\n")
        if (failOnFindings.get()) {
            throw GradleException(msg)
        }
        logger.warn(msg)
    }
}
