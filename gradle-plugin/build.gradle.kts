plugins {
    `java-gradle-plugin`
    `maven-publish`
}

java {
    toolchain { languageVersion = JavaLanguageVersion.of(17) }
}

repositories { mavenCentral() }

/** The javac plugin jar, shipped inside this plugin and handed to javac on the processor path. */
val embeddedJavacPlugin by configurations.creating {
    isCanBeConsumed = false
    isTransitive = false
}

dependencies {
    embeddedJavacPlugin(project(path = ":javac-plugin", configuration = "embedded"))
    testImplementation(project(":core"))
    testImplementation(platform("org.junit:junit-bom:5.11.4"))
    testImplementation("org.junit.jupiter:junit-jupiter")
    testImplementation("org.junit.jupiter:junit-jupiter-params")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

tasks.processResources {
    from(embeddedJavacPlugin) {
        into("smartast4j")
        rename { "smartast4j-javac.jar" }
    }
}

/** Exposes the Gradle plugin jar (which embeds smartast4j-javac.jar) for :cli auto-indexing. */
val embedded by configurations.creating {
    isCanBeConsumed = true
    isCanBeResolved = false
}

artifacts {
    add(embedded.name, tasks.jar)
}

gradlePlugin {
    plugins {
        create("smartast4j") {
            id = "smartast4j"
            implementationClass = "smartast4j.gradle.SmartAst4jGradlePlugin"
            displayName = "smartast4j"
            description = "Reports unused main-code declarations, including ones only used from tests."
        }
    }
}

tasks.test {
    useJUnitPlatform()
    maxParallelForks = 1
    // Comma-separated Gradle versions to run functional tests against, e.g. -PtestGradleVersions=8.0.2,8.14.3
    systemProperty("testGradleVersions", providers.gradleProperty("testGradleVersions").getOrElse("8.0.2,8.14.3"))
    systemProperty(
        "testKitDir",
        providers
            .gradleProperty("testKitDir")
            .getOrElse(
                layout.buildDirectory
                    .dir("testkit")
                    .get()
                    .asFile.absolutePath,
            ),
    )
}
