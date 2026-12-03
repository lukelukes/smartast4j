package smartast4j.cli;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import smartast4j.core.Json;

import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.FileTime;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * End-to-end test invoking {@code smartast4j build index}, {@code show index}, and {@code clean index} against a real
 * multi-module Gradle project whose {@code build.gradle} files do not declare the {@code smartast4j} plugin.
 */
class AutoGradleIndexEndToEndTest {

    private record RunResult(int exitCode, String stdout, String stderr) {}

    private static RunResult run(TerminalEnv env, String... args) {
        StringWriter out = new StringWriter();
        StringWriter err = new StringWriter();
        int code = SmartAst4jCli.run(args, env, new PrintWriter(out), new PrintWriter(err));
        return new RunResult(code, out.toString(), err.toString());
    }

    @Test
    void buildsShowsAndCleansIndexOnRealGradleProjectWithoutEditingBuildGradle(@TempDir Path temp) throws IOException {
        Path project = temp.resolve("sample-gradle-app");
        Path cacheDir = temp.resolve("xdg-cache/smartast4j");
        createVanillaGradleProject(project);

        String originalSettings = Files.readString(project.resolve("settings.gradle"));
        String originalCoreBuild = Files.readString(project.resolve("core/build.gradle"));
        String originalApiBuild = Files.readString(project.resolve("api/build.gradle"));

        TerminalEnv env = TerminalEnv.builder()
                .workingDir(project)
                .cacheDir(cacheDir)
                .stdoutTty(false)
                .stderrTty(false)
                .stdinTty(false)
                .build();

        // 1. Before building: show index reports missing
        RunResult before = run(env, "show", "index", "--json");
        assertEquals(ExitCodes.OK, before.exitCode(), before.stderr());
        assertEquals("missing", Json.parseObject(before.stdout()).get("freshness"));

        // 2. build index auto-invokes ./gradlew with embedded init.gradle (no build.gradle changes)
        RunResult built = run(env, "build", "index", "--json");
        assertEquals(ExitCodes.OK, built.exitCode(), built.stderr());
        assertEquals("", built.stderr()); // JSON mode keeps stderr clean on success

        Map<String, Object> buildJson = Json.parseObject(built.stdout());
        assertEquals("build index", buildJson.get("command"));
        assertEquals(Boolean.TRUE, buildJson.get("refreshed"));
        assertEquals("fresh", buildJson.get("freshness"));
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> builtModules = (List<Map<String, Object>>) buildJson.get("modules");
        assertEquals(2, builtModules.size());
        assertEquals(":api", builtModules.get(0).get("module"));
        assertEquals(":core", builtModules.get(1).get("module"));
        assertTrue(((Number) buildJson.get("declaredNodes")).intValue() >= 4);
        assertTrue(((Number) buildJson.get("totalEdges")).intValue() >= 2);

        // User's Gradle build files are completely untouched
        assertEquals(originalSettings, Files.readString(project.resolve("settings.gradle")));
        assertEquals(originalCoreBuild, Files.readString(project.resolve("core/build.gradle")));
        assertEquals(originalApiBuild, Files.readString(project.resolve("api/build.gradle")));

        // Deterministic cache materialized jar + init.gradle under XDG cache dir
        try (var shaDirs = Files.list(cacheDir)) {
            List<Path> entries = shaDirs.toList();
            assertEquals(1, entries.size());
            assertTrue(Files.isRegularFile(entries.get(0).resolve("smartast4j-gradle-plugin.jar")));
            assertTrue(Files.isRegularFile(entries.get(0).resolve("init.gradle")));
        }

        // 3. Second build index skips Gradle (freshness check)
        RunResult cached = run(env, "build", "index", "--json");
        assertEquals(ExitCodes.OK, cached.exitCode(), cached.stderr());
        assertEquals(Boolean.FALSE, Json.parseObject(cached.stdout()).get("refreshed"));

        // 4. show index renders clean table on stdout and status on stderr
        RunResult shown = run(env, "show", "index");
        assertEquals(ExitCodes.OK, shown.exitCode(), shown.stderr());
        assertTrue(shown.stdout().contains(":core"), shown.stdout());
        assertTrue(shown.stdout().contains(":api"), shown.stdout());
        assertTrue(shown.stderr().contains("Index is fresh"), shown.stderr());

        // 5. Touching a source file marks the index stale
        Path payloadFile = project.resolve("core/src/main/java/core/Payload.java");
        Files.setLastModifiedTime(payloadFile, FileTime.from(Instant.now().plusSeconds(5)));

        RunResult stale = run(env, "show", "index", "--json");
        assertEquals(ExitCodes.OK, stale.exitCode());
        Map<String, Object> staleJson = Json.parseObject(stale.stdout());
        assertEquals("stale", staleJson.get("freshness"));
        assertEquals(1, ((Number) staleJson.get("modifiedFiles")).intValue());

        // 6. clean index --dry-run lists paths without deleting them
        RunResult dryClean = run(env, "clean", "index", "--dry-run", "--json");
        assertEquals(ExitCodes.OK, dryClean.exitCode(), dryClean.stderr());
        Map<String, Object> dryJson = Json.parseObject(dryClean.stdout());
        assertEquals(Boolean.TRUE, dryJson.get("dryRun"));
        @SuppressWarnings("unchecked")
        List<String> dryPaths = (List<String>) dryJson.get("paths");
        assertTrue(dryPaths.contains("core/build/smartast4j/graph.jsonl"), dryPaths.toString());
        assertTrue(dryPaths.contains("api/build/smartast4j/graph.jsonl"), dryPaths.toString());
        assertTrue(Files.isRegularFile(project.resolve("core/build/smartast4j/graph.jsonl")));
        assertTrue(Files.isRegularFile(project.resolve("api/build/smartast4j/graph.jsonl")));

        // 7. clean index removes the cached index files
        RunResult cleaned = run(env, "clean", "index");
        assertEquals(ExitCodes.OK, cleaned.exitCode(), cleaned.stderr());
        assertTrue(cleaned.stdout().contains("core/build/smartast4j/graph.jsonl"), cleaned.stdout());
        assertTrue(cleaned.stderr().contains("Removed"), cleaned.stderr());
        assertFalse(Files.exists(project.resolve("core/build/smartast4j/graph.jsonl")));
        assertFalse(Files.exists(project.resolve("api/build/smartast4j/graph.jsonl")));

        RunResult afterClean = run(env, "show", "index", "--json");
        assertEquals(ExitCodes.OK, afterClean.exitCode());
        assertEquals("missing", Json.parseObject(afterClean.stdout()).get("freshness"));
    }

    private static void createVanillaGradleProject(Path project) throws IOException {
        Path repoRoot = Path.of(System.getProperty("repoRoot"));
        Files.createDirectories(project.resolve("gradle/wrapper"));
        copyFile(repoRoot.resolve("gradlew"), project.resolve("gradlew"));
        project.resolve("gradlew").toFile().setExecutable(true);
        if (Files.isRegularFile(repoRoot.resolve("gradlew.bat"))) {
            copyFile(repoRoot.resolve("gradlew.bat"), project.resolve("gradlew.bat"));
        }
        copyFile(
                repoRoot.resolve("gradle/wrapper/gradle-wrapper.jar"),
                project.resolve("gradle/wrapper/gradle-wrapper.jar"));
        copyFile(
                repoRoot.resolve("gradle/wrapper/gradle-wrapper.properties"),
                project.resolve("gradle/wrapper/gradle-wrapper.properties"));

        write(project, "gradle.properties", "org.gradle.java.installations.auto-download=false\n");
        write(project, "settings.gradle", """
                rootProject.name = 'sample-app'
                include 'core', 'api'
                """);
        write(project, "core/build.gradle", """
                plugins {
                    id 'java'
                }
                """);
        write(project, "api/build.gradle", """
                plugins {
                    id 'java'
                }
                dependencies {
                    implementation project(':core')
                }
                """);
        write(project, "core/src/main/java/core/Payload.java", """
                package core;
                public interface Payload {
                    String describe();
                }
                """);
        write(project, "api/src/main/java/api/JsonPayload.java", """
                package api;
                import core.Payload;
                public class JsonPayload implements Payload {
                    @Override
                    public String describe() {
                        return "json";
                    }
                    public static void main(String[] args) {
                        System.out.println(new JsonPayload().describe());
                    }
                }
                """);
    }

    private static void copyFile(Path from, Path to) throws IOException {
        Files.createDirectories(to.getParent());
        Files.copy(from, to, StandardCopyOption.REPLACE_EXISTING);
    }

    private static void write(Path root, String relative, String content) throws IOException {
        Path file = root.resolve(relative);
        Files.createDirectories(file.getParent());
        Files.writeString(file, content);
    }
}
