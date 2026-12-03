package smartast4j.cli;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import smartast4j.core.Graph;
import smartast4j.core.JsonlCodec;
import smartast4j.core.Node;
import smartast4j.core.NodeKind;

import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class IndexScannerAndCacheTest {

    @Test
    void materializesEmbeddedGradlePluginDeterministicallyUnderSha256Dir(@TempDir Path cacheRoot) throws IOException {
        EmbeddedGradlePlugin.Materialized first = EmbeddedGradlePlugin.materialize(cacheRoot);
        EmbeddedGradlePlugin.Materialized second = EmbeddedGradlePlugin.materialize(cacheRoot);

        assertEquals(first.sha256(), second.sha256());
        assertEquals(64, first.sha256().length());
        assertEquals(cacheRoot.resolve(first.sha256()).resolve("smartast4j-gradle-plugin.jar"), first.pluginJar());
        assertEquals(cacheRoot.resolve(first.sha256()).resolve("init.gradle"), first.initScript());
        assertTrue(Files.isRegularFile(first.pluginJar()));
        assertTrue(Files.size(first.pluginJar()) > 1024);

        String init = Files.readString(first.initScript());
        assertTrue(init.contains(first.pluginJar().toString()), init);
        assertTrue(init.contains("smartast4j.gradle.SmartAst4jGradlePlugin"), init);
        assertTrue(init.contains("!proj.plugins.hasPlugin('smartast4j')"), init);
    }

    @Test
    void detectsFreshStaleMissingAndCleanTargets(@TempDir Path project) throws IOException {
        Path javaFile = project.resolve("src/main/java/demo/App.java");
        Path buildGradle = project.resolve("build.gradle");
        Path versionsToml = project.resolve("gradle/libs.versions.toml");
        Path readme = project.resolve("README.md");
        Files.createDirectories(javaFile.getParent());
        Files.createDirectories(versionsToml.getParent());
        Files.writeString(javaFile, "package demo; class App {}");
        Files.writeString(buildGradle, "plugins { id 'java' }\n");
        Files.writeString(versionsToml, "[versions]\n");
        Files.writeString(readme, "hello\n");

        // Before indexing -> missing
        IndexStatus missing = IndexScanner.scan(project, false);
        assertTrue(missing.isMissing());

        // Write graph.jsonl + index work dir + unrelated lint report
        Path graphFile = project.resolve("build/smartast4j/graph.jsonl");
        Path indexWorkFile = project.resolve("build/smartast4j/index/config.properties");
        Path lintReport = project.resolve("build/reports/smartast4j/main.txt");
        Files.createDirectories(indexWorkFile.getParent());
        Files.createDirectories(lintReport.getParent());
        Files.writeString(indexWorkFile, "lint=false\n");
        Files.writeString(lintReport, "keep me\n");

        Graph g = Graph.builder()
                .addNode(new Node(
                        "demo.App",
                        "demo.App",
                        NodeKind.CLASS,
                        "demo.App",
                        "App",
                        null,
                        Set.of(),
                        null,
                        List.of(),
                        List.of(),
                        javaFile,
                        0,
                        1,
                        1,
                        "main",
                        ":",
                        false,
                        true,
                        false,
                        false))
                .build();
        JsonlCodec.write(g, graphFile);

        Instant t0 = Instant.parse("2026-01-01T12:00:00Z");
        Instant t1 = t0.plusSeconds(10);
        Instant t2 = t0.plusSeconds(20);
        Files.setLastModifiedTime(javaFile, FileTime.from(t0));
        Files.setLastModifiedTime(buildGradle, FileTime.from(t0));
        Files.setLastModifiedTime(versionsToml, FileTime.from(t0));
        Files.setLastModifiedTime(graphFile, FileTime.from(t1));
        Files.setLastModifiedTime(readme, FileTime.from(t2)); // unrelated file should NOT mark stale

        IndexStatus fresh = IndexScanner.scan(project, true);
        assertTrue(fresh.isFresh());
        assertEquals(0, fresh.modifiedFilesCount());
        assertEquals(1, fresh.modules().size());
        assertEquals(":", fresh.modules().get(0).module());
        assertEquals(1, fresh.totalDeclaredNodes());

        // Modifying libs.versions.toml or a Java source marks stale
        Files.setLastModifiedTime(versionsToml, FileTime.from(t2));
        IndexStatus staleToml = IndexScanner.scan(project, false);
        assertTrue(staleToml.isStale());
        assertEquals(1, staleToml.modifiedFilesCount());

        Files.setLastModifiedTime(javaFile, FileTime.from(t2));
        IndexStatus staleBoth = IndexScanner.scan(project, false);
        assertEquals(2, staleBoth.modifiedFilesCount());

        // findCleanTargets includes graph.jsonl + index dir, NOT reports/smartast4j
        List<Path> targets = IndexScanner.findCleanTargets(project);
        assertEquals(List.of(graphFile, project.resolve("build/smartast4j/index")), targets);
    }

    @Test
    void parsesGradleIndexTaskLinesAndRendersLiveStatusModes() {
        assertEquals(":", GradleInvoker.parseIndexedModule("> Task :smartast4jIndex"));
        assertEquals(":core", GradleInvoker.parseIndexedModule("> Task :core:smartast4jIndex UP-TO-DATE"));
        assertEquals(":services:api", GradleInvoker.parseIndexedModule("> Task :services:api:smartast4jIndex"));
        assertEquals(null, GradleInvoker.parseIndexedModule("> Task :core:compileJava"));

        // TTY animated live line uses \r + CSI K and restores cursor on clear/interrupt
        TerminalEnv ttyEnv = TerminalEnv.builder().stderrTty(true).columns(60).build();
        TerminalCapabilities ttyCaps =
                TerminalCapabilities.from(ttyEnv, ConfigLoader.load(ttyEnv, null, Map.of(), List.of()));
        StringWriter ttyErr = new StringWriter();
        LiveStatusLine ttyStatus = new LiveStatusLine(new PrintWriter(ttyErr), ttyCaps, false);
        ttyStatus.start("Indexing project with Gradle…");
        assertEquals("", ttyErr.toString()); // quiet before 1s threshold
        ttyStatus.tick("Indexing project with Gradle…", 4_000);
        assertTrue(ttyErr.toString().contains("\u001B[?25l"));
        assertTrue(ttyErr.toString().contains("\r\u001B[K"));
        assertTrue(ttyErr.toString().contains("0:04"));
        ttyStatus.interrupt();
        assertTrue(ttyErr.toString().contains("\u001B[?25h"));
        assertTrue(ttyErr.toString().contains("interrupted"));

        // Non-TTY emits plain milestone lines with no \r or ANSI
        TerminalEnv pipeEnv = TerminalEnv.builder().stderrTty(false).build();
        TerminalCapabilities pipeCaps =
                TerminalCapabilities.from(pipeEnv, ConfigLoader.load(pipeEnv, null, Map.of(), List.of()));
        StringWriter pipeErr = new StringWriter();
        LiveStatusLine pipeStatus = new LiveStatusLine(new PrintWriter(pipeErr), pipeCaps, false);
        pipeStatus.start("Indexing project with Gradle...");
        pipeStatus.tick("ignored off tty", 4_000);
        pipeStatus.moduleCompleted(":core", 1);
        pipeStatus.clear();
        assertFalse(pipeErr.toString().contains("\r"));
        assertFalse(pipeErr.toString().contains("\u001B["));
        assertTrue(pipeErr.toString().contains("Indexing project with Gradle..."));
        assertTrue(pipeErr.toString().contains("[:core] indexed (1)"));
    }

    @Test
    void showsBufferedGradleLogsOnlyOnFailureAndCleansUpOnInterrupt(@TempDir Path dir) throws Exception {
        // Fake failing ./gradlew
        Path failProject = dir.resolve("failing");
        Files.createDirectories(failProject);
        Path failWrapper = failProject.resolve("gradlew");
        Files.writeString(failWrapper, "#!/bin/sh\necho 'FAILURE: broken java compile' >&2\nexit 1\n");
        failWrapper.toFile().setExecutable(true);

        TerminalEnv failEnv = TerminalEnv.builder()
                .workingDir(failProject)
                .cacheDir(dir.resolve("cache"))
                .stdoutTty(false)
                .stderrTty(false)
                .build();
        StringWriter out = new StringWriter();
        StringWriter err = new StringWriter();
        int code =
                SmartAst4jCli.run(new String[] {"build", "index"}, failEnv, new PrintWriter(out), new PrintWriter(err));
        assertEquals(ExitCodes.RUNTIME_ERROR, code);
        assertEquals("", out.toString());
        assertTrue(err.toString().contains("FAILURE: broken java compile"), err.toString());
        assertTrue(err.toString().contains("indexing failed"), err.toString());

        // Fake slow ./gradlew interrupted mid-run -> exit 130
        Path slowProject = dir.resolve("slow");
        Files.createDirectories(slowProject);
        Path slowWrapper = slowProject.resolve("gradlew");
        Files.writeString(slowWrapper, "#!/bin/sh\nsleep 30\n");
        slowWrapper.toFile().setExecutable(true);

        TerminalEnv slowEnv = TerminalEnv.builder()
                .workingDir(slowProject)
                .cacheDir(dir.resolve("cache"))
                .stdoutTty(false)
                .stderrTty(false)
                .build();
        StringWriter slowOut = new StringWriter();
        StringWriter slowErr = new StringWriter();
        AtomicInteger exitHolder = new AtomicInteger(-1);
        Thread worker = new Thread(() -> exitHolder.set(SmartAst4jCli.run(
                new String[] {"build", "index"}, slowEnv, new PrintWriter(slowOut), new PrintWriter(slowErr))));
        worker.start();
        Thread.sleep(250);
        worker.interrupt();
        worker.join(5_000);

        assertEquals(ExitCodes.INTERRUPTED, exitHolder.get());
        assertTrue(slowErr.toString().contains("interrupted"), slowErr.toString());
    }
}
