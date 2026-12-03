package smartast4j.cli;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.PrintWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Invokes {@code ./gradlew --init-script <init.gradle> smartast4jIndex} with bounded log buffering, live 1-line TTY
 * status (or non-TTY milestones), and {@code SIGINT}/{@code SIGTERM} child-process cleanup.
 */
public final class GradleInvoker {
    private static final int MAX_BUFFERED_LINES = 200;
    private static final long LIVE_STATUS_DELAY_MS = 1_000L;
    private static final long SPINNER_INTERVAL_MS = 120L;
    private static final Pattern INDEX_TASK_LINE = Pattern.compile("^> Task (.*:)?smartast4jIndex(\\s.*)?$");

    public record Result(int modulesIndexed, long durationMillis) {}

    private GradleInvoker() {}

    public static Result run(CliContext ctx, boolean force) {
        Path projectDir = ctx.config().projectDir();
        TerminalEnv env = ctx.env();
        TerminalCapabilities caps = ctx.capabilities();
        EffectiveConfig cfg = ctx.config();

        List<String> gradleCommand = resolveGradleExecutable(projectDir, env);
        EmbeddedGradlePlugin.Materialized plugin = EmbeddedGradlePlugin.materialize(env.cacheDir());

        List<String> cmd = new ArrayList<>(gradleCommand);
        cmd.add("--init-script");
        cmd.add(plugin.initScript().toString());
        cmd.add("smartast4jIndex");
        if (force) {
            cmd.add("--rerun");
        }
        cmd.add("--console=plain");

        PrintWriter stderr = ctx.stderr();
        boolean suppressChatter =
                cfg.quiet() || ctx.options().json() || ctx.options().plain();
        if (cfg.verbose() && !cfg.quiet()) {
            stderr.println("smartast4j: init script " + plugin.initScript());
            stderr.println("smartast4j: running " + String.join(" ", cmd));
            stderr.flush();
        }

        LiveStatusLine status = new LiveStatusLine(stderr, caps, suppressChatter || cfg.debug());
        Deque<String> ringBuffer = new ArrayDeque<>(MAX_BUFFERED_LINES);
        AtomicInteger completedModules = new AtomicInteger();

        long startNanos = System.nanoTime();
        status.start("Indexing project with Gradle" + caps.glyphs().ellipsis());

        ProcessBuilder pb = new ProcessBuilder(cmd);
        pb.directory(projectDir.toFile());
        pb.redirectErrorStream(true);
        // Forward synthetic env overrides when running in tests (e.g., GRADLE_USER_HOME)
        String gradleUserHome = env.env("GRADLE_USER_HOME");
        if (gradleUserHome != null && !gradleUserHome.isBlank()) {
            pb.environment().put("GRADLE_USER_HOME", gradleUserHome);
        }

        Process process;
        try {
            process = pb.start();
        } catch (IOException e) {
            status.clear();
            throw CliException.runtime(
                    "failed to start Gradle (" + gradleCommand.get(0) + "): " + e.getMessage(),
                    "ensure ./gradlew is executable or gradle is on PATH",
                    e);
        }

        Thread shutdownHook = new Thread(() -> {
            destroyProcessTree(process);
            status.interrupt();
        });
        Runtime.getRuntime().addShutdownHook(shutdownHook);

        Thread reader = new Thread(
                () -> {
                    try (BufferedReader br = new BufferedReader(
                            new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
                        String line;
                        while ((line = br.readLine()) != null) {
                            synchronized (ringBuffer) {
                                if (ringBuffer.size() >= MAX_BUFFERED_LINES) {
                                    ringBuffer.removeFirst();
                                }
                                ringBuffer.addLast(line);
                            }
                            if (cfg.debug()) {
                                stderr.println(line);
                                stderr.flush();
                            }
                            String mod = parseIndexedModule(line);
                            if (mod != null) {
                                int count = completedModules.incrementAndGet();
                                status.moduleCompleted(mod, count);
                            }
                        }
                    } catch (IOException ignored) {
                        // Stream closed on process termination
                    }
                },
                "smartast4j-gradle-reader");
        reader.setDaemon(true);
        reader.start();

        int exitCode;
        try {
            while (!process.waitFor(SPINNER_INTERVAL_MS, TimeUnit.MILLISECONDS)) {
                long elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNanos);
                if (elapsedMs >= LIVE_STATUS_DELAY_MS) {
                    int done = completedModules.get();
                    String msg = done > 0
                            ? "Indexing project with Gradle (" + done + " module" + (done == 1 ? "" : "s") + ")"
                                    + caps.glyphs().ellipsis()
                            : "Indexing project with Gradle" + caps.glyphs().ellipsis();
                    status.tick(msg, elapsedMs);
                }
            }
            exitCode = process.exitValue();
            reader.join(5_000L);
        } catch (InterruptedException e) {
            destroyProcessTree(process);
            removeShutdownHookQuietly(shutdownHook);
            status.interrupt();
            Thread.currentThread().interrupt();
            throw new CliException(ExitCodes.INTERRUPTED, "interrupted", "interrupted");
        }

        removeShutdownHookQuietly(shutdownHook);
        status.clear();
        long durationMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNanos);

        if (exitCode != 0) {
            if (!cfg.debug()) {
                synchronized (ringBuffer) {
                    for (String line : ringBuffer) {
                        stderr.println(line);
                    }
                }
                stderr.flush();
            }
            throw CliException.runtime(
                    "indexing failed; fix compile errors or retry with --no-refresh",
                    "fix Gradle compile errors or re-run with --debug",
                    null);
        }

        return new Result(completedModules.get(), durationMs);
    }

    static List<String> resolveGradleExecutable(Path projectDir, TerminalEnv env) {
        boolean windows =
                System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win");
        Path wrapper = projectDir.resolve(windows ? "gradlew.bat" : "gradlew");
        if (Files.isRegularFile(wrapper)) {
            if (!windows && !Files.isExecutable(wrapper)) {
                return List.of("sh", wrapper.toAbsolutePath().toString());
            }
            return List.of(wrapper.toAbsolutePath().toString());
        }
        String pathEnv = env.env("PATH");
        if (pathEnv == null) pathEnv = System.getenv("PATH");
        if (pathEnv != null) {
            String binName = windows ? "gradle.bat" : "gradle";
            for (String entry : pathEnv.split(java.io.File.pathSeparator)) {
                if (entry.isBlank()) continue;
                Path candidate = Path.of(entry).resolve(binName);
                if (Files.isRegularFile(candidate) && Files.isExecutable(candidate)) {
                    return List.of(candidate.toAbsolutePath().toString());
                }
            }
        }
        throw CliException.runtime(
                "no Gradle wrapper (./gradlew) or gradle binary found in " + projectDir,
                "run from a Gradle project root or pass -p <DIR>",
                null);
    }

    static String parseIndexedModule(String gradleLine) {
        Matcher m = INDEX_TASK_LINE.matcher(gradleLine.trim());
        if (!m.matches()) return null;
        String prefix = m.group(1);
        if (prefix == null || prefix.isEmpty() || ":".equals(prefix)) {
            return ":";
        }
        return prefix.endsWith(":") ? prefix.substring(0, prefix.length() - 1) : prefix;
    }

    private static void destroyProcessTree(Process process) {
        if (process == null) return;
        try {
            process.toHandle().descendants().forEach(ProcessHandle::destroy);
            process.destroy();
            if (!process.waitFor(2, TimeUnit.SECONDS)) {
                process.toHandle().descendants().forEach(ProcessHandle::destroyForcibly);
                process.destroyForcibly();
            }
        } catch (InterruptedException e) {
            process.destroyForcibly();
            Thread.currentThread().interrupt();
        } catch (RuntimeException ignored) {
            process.destroyForcibly();
        }
    }

    private static void removeShutdownHookQuietly(Thread hook) {
        try {
            Runtime.getRuntime().removeShutdownHook(hook);
        } catch (IllegalStateException ignored) {
            // JVM already shutting down
        }
    }
}
