package smartast4j.gradle;

import org.gradle.testkit.runner.BuildResult;
import org.gradle.testkit.runner.GradleRunner;
import org.gradle.testkit.runner.TaskOutcome;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import smartast4j.core.EdgeKind;
import smartast4j.core.Graph;
import smartast4j.core.GraphMerger;
import smartast4j.core.JsonlCodec;
import smartast4j.core.Node;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Runs the plugin in real builds with real Spring, Lombok and Jackson on each supported Gradle version. */
class SmartAst4jFunctionalTest {
    static final Set<String> EXPECTED = Set.of(
            "class demo.LegacyFormatter is only used from tests (integrationTest)",
            "field GreetingService.counter is assigned but never read",
            "method GreetingService.formatForTest(String) is only used from tests (test)",
            "method GreetingService.a() is never used",
            "method GreetingService.b() is only used by unused code",
            "field Paths.UNUSED is only used from tests (integrationTest, test)");

    @TempDir
    Path project;

    static Stream<String> gradleVersions() {
        return Arrays.stream(System.getProperty("testGradleVersions").split(","))
                .map(String::trim);
    }

    @ParameterizedTest(name = "Gradle {0}")
    @MethodSource("gradleVersions")
    void reportsUnusedAndTestOnlyCodeInASpringLombokProject(String gradleVersion) throws IOException {
        writeFixture("");

        BuildResult first =
                runner(gradleVersion, "check", "--configuration-cache").build();
        assertEquals(TaskOutcome.SUCCESS, first.task(":smartast4j").getOutcome());
        assertEquals(new TreeSet<>(EXPECTED), reportMessages());
        assertTrue(
                first.getOutput().contains("warning: [smartast4j] method GreetingService.a() is never used"),
                first.getOutput());
        assertTrue(first.getOutput().contains("smartast4j: 6 unused declarations"), first.getOutput());
        String json = Files.readString(project.resolve("build/reports/smartast4j/main.json"));
        assertEquals(6, json.split("\"qualifiedName\"", -1).length - 1, json);
        assertTrue(json.contains("\"qualifiedName\": \"demo.GreetingService#formatForTest(java.lang.String)\""), json);
        assertTrue(json.contains("\"path\": \"src/main/java/demo/GreetingService.java\""), json);
        String sarif = Files.readString(project.resolve("build/reports/smartast4j/main.sarif"));
        assertTrue(sarif.contains("\"uri\": \"src/main/java/demo/GreetingService.java\""), sarif);
        assertTrue(sarif.contains("\"ruleId\": \"only-used-from-tests\""), sarif);

        // TestKit's injected plugin classpath prevents configuration cache reuse, so this only checks up-to-date-ness;
        // configuration cache problems would already have failed the first run.
        BuildResult second =
                runner(gradleVersion, "check", "--configuration-cache").build();
        assertEquals(TaskOutcome.UP_TO_DATE, second.task(":smartast4j").getOutcome());

        Files.writeString(
                project.resolve("build.gradle"),
                Files.readString(project.resolve("build.gradle")) + "smartast4j { failOnFindings = true }\n");
        BuildResult failing =
                runner(gradleVersion, "smartast4j", "--configuration-cache").buildAndFail();
        assertTrue(failing.getOutput().contains("smartast4j: 6 unused declarations"), failing.getOutput());
    }

    @ParameterizedTest(name = "Gradle {0}")
    @MethodSource("gradleVersions")
    void respectsUserCompilerSettingsAndExtensionConfig(String gradleVersion) throws IOException {
        writeFixture("""
                tasks.withType(JavaCompile).configureEach { options.compilerArgs += ['-Werror', '-Xlint:all'] }
                smartast4j {
                    excludeClasses = ['demo.Legacy*']
                    entryPointAnnotations = ['demo.KeepMe']
                    testSourceSets = []
                }
                """);
        Files.writeString(src("demo/KeepMe.java"), "package demo;\npublic @interface KeepMe { }\n");
        Files.writeString(
                src("demo/Paths.java"),
                Files.readString(src("demo/Paths.java"))
                        .replace("static final String UNUSED", "@KeepMe static final String UNUSED"));

        BuildResult result = runner(gradleVersion, "smartast4j").build();
        assertEquals(TaskOutcome.SUCCESS, result.task(":smartast4j").getOutcome());
        Set<String> expected = new TreeSet<>(EXPECTED);
        expected.remove("class demo.LegacyFormatter is only used from tests (integrationTest)");
        expected.remove("field Paths.UNUSED is only used from tests (integrationTest, test)");
        expected.remove("method GreetingService.formatForTest(String) is only used from tests (test)");
        expected.add("method GreetingService.formatForTest(String) is never used"); // tests not compiled
        assertEquals(expected, reportMessages());

        Files.writeString(
                project.resolve("build.gradle"),
                Files.readString(project.resolve("build.gradle"))
                        .replace("testSourceSets = []", "testSourceSets = ['test', 'functionalTest']"));
        BuildResult unknown = runner(gradleVersion, "smartast4j").buildAndFail();
        assertTrue(
                unknown.getOutput().contains("smartast4j.testSourceSets: no source set 'functionalTest'"),
                unknown.getOutput());
    }

    @ParameterizedTest(name = "Gradle {0}")
    @MethodSource("gradleVersions")
    void indexesSemanticGraphEvenWhenFailOnFindingsIsTrueAndCachesResult(String gradleVersion) throws IOException {
        writeFixture("""
                tasks.withType(JavaCompile).configureEach { options.compilerArgs += ['-Werror', '-Xlint:all,-processing'] }
                smartast4j { failOnFindings = true }
                """);

        BuildResult first = runner(gradleVersion, "smartast4jIndex", "--configuration-cache")
                .build();
        assertEquals(TaskOutcome.SUCCESS, first.task(":smartast4jIndex").getOutcome());
        assertFalse(first.getOutput().contains("[smartast4j]"), first.getOutput());
        assertFalse(Files.exists(project.resolve("build/reports/smartast4j/main.txt")));

        Path graphFile = project.resolve("build/smartast4j/graph.jsonl");
        assertTrue(Files.isRegularFile(graphFile));
        Graph graph = JsonlCodec.read(graphFile);

        Node service = graph.node("demo.GreetingService");
        assertNotNull(service);
        assertEquals(":", service.module());
        assertEquals("main", service.sourceSet());
        assertFalse(service.external());

        Node testClass = graph.node("demo.GreetingServiceTest");
        assertNotNull(testClass);
        assertEquals(":", testClass.module());
        assertEquals("test", testClass.sourceSet());

        Node integrationTest = graph.node("demo.LegacyIT");
        assertNotNull(integrationTest);
        assertEquals("integrationTest", integrationTest.sourceSet());

        assertTrue(graph.outgoing("demo.spi.HelloGreeter").stream()
                .anyMatch(e -> e.kind() == EdgeKind.IMPLEMENTS && "demo.spi.Greeter".equals(e.toId())));
        assertTrue(graph.outgoing("demo.GreetingService").stream()
                .anyMatch(e -> e.kind() == EdgeKind.ANNOTATED_WITH
                        && "org.springframework.stereotype.Service".equals(e.toId())));
        assertTrue(graph.outgoing("demo.GreetingController#greet(java.lang.String)").stream()
                .anyMatch(e -> e.kind() == EdgeKind.CALLS
                        && "demo.GreetingService#greet(java.lang.String)".equals(e.toId())
                        && "main".equals(e.sourceSet())));
        assertTrue(graph.outgoing("demo.GreetingServiceTest#usesTestOnlyCode()").stream()
                .anyMatch(e -> e.kind() == EdgeKind.CALLS
                        && "demo.GreetingService#formatForTest(java.lang.String)".equals(e.toId())
                        && "test".equals(e.sourceSet())));

        BuildResult second = runner(gradleVersion, "smartast4jIndex", "--configuration-cache")
                .build();
        assertEquals(TaskOutcome.UP_TO_DATE, second.task(":smartast4jIndex").getOutcome());

        // Modifying a source invalidates the index and updates graph.jsonl.
        write("src/main/java/demo/Added.java", "package demo;\npublic class Added {}\n");
        BuildResult third = runner(gradleVersion, "smartast4jIndex", "--configuration-cache")
                .build();
        assertEquals(TaskOutcome.SUCCESS, third.task(":smartast4jIndex").getOutcome());
        assertNotNull(JsonlCodec.read(graphFile).node("demo.Added"));
    }

    @ParameterizedTest(name = "Gradle {0}")
    @MethodSource("gradleVersions")
    void indexesMultiModuleProjectWithModulePathsAndRunsAlongsideCheck(String gradleVersion) throws IOException {
        write("settings.gradle", """
                rootProject.name = 'multi'
                include 'core', 'api'
                """);
        write("gradle.properties", "org.gradle.java.installations.auto-download=false\n");
        write("build.gradle", """
                plugins {
                    id 'smartast4j' apply false
                }
                subprojects {
                    apply plugin: 'java'
                    apply plugin: 'smartast4j'
                }
                """);
        write("core/build.gradle", "smartast4j { failOnFindings = true }\n");
        write("api/build.gradle", """
                dependencies {
                    implementation project(':core')
                }
                """);
        write("core/src/main/java/core/Payload.java", """
                package core;
                public interface Payload {
                    String value();
                }
                """);
        write("api/src/main/java/api/HttpPayload.java", """
                package api;
                import core.Payload;
                public class HttpPayload implements Payload {
                    @Override public String value() { return "ok"; }
                    public static void main(String[] args) {
                        System.out.println(new HttpPayload().value());
                    }
                }
                """);

        BuildResult first = runner(gradleVersion, "smartast4jIndex", "--configuration-cache")
                .build();
        assertEquals(TaskOutcome.SUCCESS, first.task(":core:smartast4jIndex").getOutcome());
        assertEquals(TaskOutcome.SUCCESS, first.task(":api:smartast4jIndex").getOutcome());

        Graph coreGraph = JsonlCodec.read(project.resolve("core/build/smartast4j/graph.jsonl"));
        Graph apiGraph = JsonlCodec.read(project.resolve("api/build/smartast4j/graph.jsonl"));
        assertEquals(":core", coreGraph.node("core.Payload").module());
        assertEquals(":api", apiGraph.node("api.HttpPayload").module());
        assertTrue(apiGraph.node("core.Payload").external());

        Graph merged = GraphMerger.merge(coreGraph, apiGraph);
        assertFalse(merged.node("core.Payload").external());
        assertEquals(":core", merged.node("core.Payload").module());
        assertTrue(merged.outgoing("api.HttpPayload").stream()
                .anyMatch(e -> e.kind() == EdgeKind.IMPLEMENTS && "core.Payload".equals(e.toId())));

        BuildResult second = runner(gradleVersion, "smartast4jIndex", "--configuration-cache")
                .build();
        assertEquals(
                TaskOutcome.UP_TO_DATE, second.task(":core:smartast4jIndex").getOutcome());
        assertEquals(TaskOutcome.UP_TO_DATE, second.task(":api:smartast4jIndex").getOutcome());

        // Running check and smartast4jIndex together does not clash on task outputs.
        write("core/build.gradle", "smartast4j { failOnFindings = false }\n");
        BuildResult combined = runner(gradleVersion, "check", "smartast4jIndex", "--configuration-cache")
                .build();
        assertEquals(TaskOutcome.SUCCESS, combined.task(":core:smartast4j").getOutcome());
        assertEquals(TaskOutcome.SUCCESS, combined.task(":api:smartast4j").getOutcome());
        assertEquals(
                TaskOutcome.UP_TO_DATE, combined.task(":core:smartast4jIndex").getOutcome());
        assertEquals(
                TaskOutcome.UP_TO_DATE, combined.task(":api:smartast4jIndex").getOutcome());
    }

    private GradleRunner runner(String gradleVersion, String... args) {
        return GradleRunner.create()
                .withGradleVersion(gradleVersion)
                .withTestKitDir(new File(System.getProperty("testKitDir")))
                .withProjectDir(project.toFile())
                .withPluginClasspath()
                .withArguments(Stream.concat(Stream.of("--stacktrace", "--warning-mode=fail"), Arrays.stream(args))
                        .toList())
                .forwardOutput();
    }

    private Set<String> reportMessages() throws IOException {
        List<String> lines = Files.readAllLines(project.resolve("build/reports/smartast4j/main.txt"));
        for (String line : lines) {
            assertTrue(line.startsWith(project.toRealPath().toString()) || line.startsWith(project.toString()), line);
        }
        return lines.stream()
                .map(l -> l.replaceFirst("^.*?\\.java:\\d+:\\d+: ", ""))
                .collect(Collectors.toCollection(TreeSet::new));
    }

    private Path src(String path) {
        return project.resolve("src/main/java/" + path);
    }

    private void write(String path, String content) throws IOException {
        Path file = project.resolve(path);
        Files.createDirectories(file.getParent());
        Files.writeString(file, content);
    }

    private void writeFixture(String extraBuildScript) throws IOException {
        write("settings.gradle", "rootProject.name = 'demo'\n");
        write("gradle.properties", "org.gradle.java.installations.auto-download=false\n");
        write("build.gradle", """
                plugins {
                    id 'java'
                    id 'smartast4j'
                }
                repositories { mavenCentral() }
                dependencies {
                    compileOnly 'org.projectlombok:lombok:1.18.38'
                    annotationProcessor 'org.projectlombok:lombok:1.18.38'
                    implementation 'org.springframework:spring-context:6.1.14'
                    implementation 'org.springframework:spring-web:6.1.14'
                    implementation 'com.fasterxml.jackson.core:jackson-annotations:2.17.2'
                    implementation 'org.slf4j:slf4j-api:2.0.16'
                    testImplementation 'org.junit.jupiter:junit-jupiter:5.11.4'
                    testRuntimeOnly 'org.junit.platform:junit-platform-launcher:1.11.4'
                }
                test { useJUnitPlatform() }
                sourceSets {
                    integrationTest {
                        compileClasspath += sourceSets.main.output
                        runtimeClasspath += sourceSets.main.output
                    }
                }
                configurations { integrationTestImplementation.extendsFrom implementation }
                """ + extraBuildScript);
        write("src/main/java/demo/DemoApplication.java", """
                package demo;

                import java.util.ServiceLoader;
                import org.springframework.context.annotation.*;
                import demo.spi.Greeter;

                @Configuration
                @ComponentScan
                public class DemoApplication {
                    public static void main(String[] args) {
                        new AnnotationConfigApplicationContext(DemoApplication.class);
                        ServiceLoader.load(Greeter.class).forEach(g -> System.out.println(g.name()));
                    }

                    @Bean
                    java.time.Clock clock() { return java.time.Clock.systemUTC(); }
                }
                """);
        write("src/main/java/demo/GreetingController.java", """
                package demo;

                import lombok.RequiredArgsConstructor;
                import org.springframework.web.bind.annotation.*;

                @RestController
                @RequiredArgsConstructor
                public class GreetingController {
                    private final GreetingService service;

                    @GetMapping(Paths.GREET)
                    public GreetingDto greet(@RequestParam String name) {
                        return service.greet(name);
                    }
                }
                """);
        write("src/main/java/demo/GreetingService.java", """
                package demo;

                import lombok.RequiredArgsConstructor;
                import org.springframework.stereotype.Service;

                @Service
                @RequiredArgsConstructor
                public class GreetingService {
                    private final Mailer mailer;
                    private final java.time.Clock clock;
                    private int counter;

                    public GreetingDto greet(String name) {
                        counter++;
                        mailer.send(name);
                        return GreetingDto.builder().message("Hello " + name).at(clock.instant()).build();
                    }

                    String formatForTest(String s) { return s.trim(); }

                    void a() { b(); }

                    private void b() { }
                }
                """);
        write("src/main/java/demo/Mailer.java", """
                package demo;

                import lombok.extern.slf4j.Slf4j;
                import org.springframework.stereotype.Component;

                @Slf4j
                @Component
                class Mailer {
                    void send(String to) { }
                }
                """);
        write("src/main/java/demo/GreetingDto.java", """
                package demo;

                import lombok.Builder;
                import lombok.Value;

                @Value
                @Builder
                public class GreetingDto {
                    String message;
                    java.time.Instant at;
                    String neverSet;
                }
                """);
        write("src/main/java/demo/Paths.java", """
                package demo;

                final class Paths {
                    static final String GREET = "/greet";
                    static final String UNUSED = "/unused";
                    private Paths() { }
                }
                """);
        write("src/main/java/demo/LegacyFormatter.java", """
                package demo;

                class LegacyFormatter {
                    String format(String s) { return s; }
                }
                """);
        write("src/main/java/demo/spi/Greeter.java", """
                package demo.spi;

                public interface Greeter { String name(); }
                """);
        write("src/main/java/demo/spi/HelloGreeter.java", """
                package demo.spi;

                public class HelloGreeter implements Greeter {
                    @Override public String name() { return "hello"; }
                }
                """);
        write("src/main/resources/META-INF/services/demo.spi.Greeter", "demo.spi.HelloGreeter\n");
        write("src/test/java/demo/GreetingServiceTest.java", """
                package demo;

                class GreetingServiceTest {
                    @org.junit.jupiter.api.Test
                    void usesTestOnlyCode() { new GreetingService(null, null).formatForTest(Paths.UNUSED); }
                }
                """);
        write("src/integrationTest/java/demo/LegacyIT.java", """
                package demo;

                class LegacyIT {
                    void formatsLegacy() { new LegacyFormatter().format(Paths.UNUSED); }
                }
                """);
    }
}
