package smartast4j.cli;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import smartast4j.core.Json;

import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SmartAst4jCliTest {

    private record RunResult(int exitCode, String stdout, String stderr) {}

    private static RunResult run(TerminalEnv env, String... args) {
        StringWriter out = new StringWriter();
        StringWriter err = new StringWriter();
        int code = SmartAst4jCli.run(args, env, new PrintWriter(out), new PrintWriter(err));
        return new RunResult(code, out.toString(), err.toString());
    }

    private static TerminalEnv nonTtyEnv(Path dir) {
        return TerminalEnv.builder()
                .workingDir(dir)
                .stdoutTty(false)
                .stderrTty(false)
                .stdinTty(false)
                .build();
    }

    @Test
    void exitCodeConstantsMatchContract() {
        assertEquals(0, ExitCodes.OK);
        assertEquals(1, ExitCodes.RUNTIME_ERROR);
        assertEquals(2, ExitCodes.USAGE_ERROR);
        assertEquals(3, ExitCodes.FINDINGS);
        assertEquals(4, ExitCodes.SYMBOL_ERROR);
        assertEquals(130, ExitCodes.INTERRUPTED);
    }

    @Test
    void helpAndVersionGoToStdoutAndExitZero(@TempDir Path dir) {
        RunResult help = run(nonTtyEnv(dir), "--help");
        assertEquals(ExitCodes.OK, help.exitCode());
        assertTrue(help.stdout().contains("Examples:"), help.stdout());
        assertTrue(help.stdout().contains("smartast4j show config"), help.stdout());
        assertEquals("", help.stderr());

        RunResult subHelp = run(nonTtyEnv(dir), "show", "config", "-h");
        assertEquals(ExitCodes.OK, subHelp.exitCode());
        assertTrue(subHelp.stdout().contains("Usage: smartast4j show config"), subHelp.stdout());
        assertEquals("", subHelp.stderr());

        RunResult ver = run(nonTtyEnv(dir), "--version");
        assertEquals(ExitCodes.OK, ver.exitCode());
        assertTrue(ver.stdout().startsWith("smartast4j "), ver.stdout());
        assertEquals("", ver.stderr());
    }

    @Test
    void bareVerbsAndUsageErrorsGoToStderrAndExitTwo(@TempDir Path dir) {
        RunResult bareRoot = run(nonTtyEnv(dir));
        assertEquals(ExitCodes.USAGE_ERROR, bareRoot.exitCode());
        assertEquals("", bareRoot.stdout());
        assertTrue(bareRoot.stderr().contains("Usage: smartast4j"), bareRoot.stderr());

        RunResult bareShow = run(nonTtyEnv(dir), "show");
        assertEquals(ExitCodes.USAGE_ERROR, bareShow.exitCode());
        assertEquals("", bareShow.stdout());
        assertTrue(bareShow.stderr().contains("config"), bareShow.stderr());

        // -v is intentionally not defined (ambiguous between --verbose and --version)
        RunResult shortV = run(nonTtyEnv(dir), "-v");
        assertEquals(ExitCodes.USAGE_ERROR, shortV.exitCode());
        assertEquals("", shortV.stdout());
        assertTrue(shortV.stderr().contains("smartast4j:"), shortV.stderr());
        assertTrue(shortV.stderr().contains("Try 'smartast4j --help'"), shortV.stderr());

        // Typo suggestion on misspelled command
        RunResult typo = run(nonTtyEnv(dir), "shwo");
        assertEquals(ExitCodes.USAGE_ERROR, typo.exitCode());
        assertEquals("", typo.stdout());
        assertTrue(typo.stderr().contains("show"), typo.stderr());

        // Invalid --color enum value
        RunResult badColor = run(nonTtyEnv(dir), "show", "config", "--color=rainbow");
        assertEquals(ExitCodes.USAGE_ERROR, badColor.exitCode());
        assertEquals("", badColor.stdout());
        assertTrue(badColor.stderr().contains("rainbow"), badColor.stderr());

        // Conflicting --json and --plain
        RunResult conflict = run(nonTtyEnv(dir), "show", "config", "--json", "--plain");
        assertEquals(ExitCodes.USAGE_ERROR, conflict.exitCode());
        assertEquals("", conflict.stdout());
        assertTrue(conflict.stderr().contains("conflicting options"), conflict.stderr());
    }

    @Test
    void usageErrorUnderJsonEmitsStructuredJsonEnvelope(@TempDir Path dir) {
        RunResult res = run(nonTtyEnv(dir), "show", "config", "--json", "--bogus");
        assertEquals(ExitCodes.USAGE_ERROR, res.exitCode());
        assertEquals("", res.stderr());

        Map<String, Object> envelope = Json.parseObject(res.stdout());
        assertEquals("smartast4j", envelope.get("tool"));
        assertEquals(1, ((Number) envelope.get("schemaVersion")).intValue());
        @SuppressWarnings("unchecked")
        Map<String, Object> error = (Map<String, Object>) envelope.get("error");
        assertEquals("usage_error", error.get("code"));
        assertTrue(error.get("message").toString().contains("--bogus"));
    }

    @Test
    void separatesStdoutDataFromStderrStatusWhenPiped(@TempDir Path dir) {
        // stdout piped, stderr is a TTY
        TerminalEnv env = TerminalEnv.builder()
                .workingDir(dir)
                .stdoutTty(false)
                .stderrTty(true)
                .columns(80)
                .build();

        RunResult res = run(env, "show", "config");
        assertEquals(ExitCodes.OK, res.exitCode());

        // stdout has clean table data with ZERO ANSI escapes and no status/hints
        assertFalse(res.stdout().contains("\u001B["), res.stdout());
        assertTrue(res.stdout().contains("KEY"), res.stdout());
        assertTrue(res.stdout().contains("refresh"), res.stdout());
        assertFalse(res.stdout().contains("Next:"), res.stdout());
        assertFalse(res.stdout().contains("settings loaded"), res.stdout());

        // stderr has status + Next: hint (with ANSI green checkmark because stderr IS a TTY)
        assertTrue(res.stderr().contains("settings loaded"), res.stderr());
        assertTrue(res.stderr().contains("Next: smartast4j show config --json"), res.stderr());
        assertTrue(res.stderr().contains("\u001B[32m"), res.stderr());
    }

    @Test
    void globalFlagsWorkBeforeOrAfterSubcommandsWithLastFlagWins(@TempDir Path dir) {
        RunResult res = run(
                nonTtyEnv(dir),
                "--no-refresh",
                "--color=always",
                "show",
                "config",
                "--refresh",
                "--no-color",
                "--json");
        assertEquals(ExitCodes.OK, res.exitCode());
        assertEquals("", res.stderr());

        Map<String, Object> parsed = Json.parseObject(res.stdout());
        assertEquals("show config", parsed.get("command"));
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> settings = (List<Map<String, Object>>) parsed.get("settings");
        Map<String, String> values = settings.stream()
                .collect(java.util.stream.Collectors.toMap(
                        m -> m.get("key").toString(), m -> m.get("value").toString()));
        assertEquals("true", values.get("refresh"));
        assertEquals("never", values.get("color"));
    }

    @Test
    void respectsNoColorAndTermDumbAndAccessibleAndNarrowAndPlainAndOutputFile(@TempDir Path dir) throws IOException {
        // NO_COLOR=1 suppresses ANSI colour SGR codes (31/32/35/36) on TTY
        TerminalEnv noColorTty = TerminalEnv.builder()
                .workingDir(dir)
                .stdoutTty(true)
                .stderrTty(true)
                .columns(80)
                .putEnv("NO_COLOR", "1")
                .build();
        RunResult noColorRes = run(noColorTty, "show", "config");
        assertEquals(ExitCodes.OK, noColorRes.exitCode());
        assertFalse(noColorRes.stdout().contains("\u001B[36m"), noColorRes.stdout());
        assertFalse(noColorRes.stderr().contains("\u001B[32m"), noColorRes.stderr());

        // TERM=dumb activates linear accessible mode with zero ANSI escapes
        TerminalEnv dumb = TerminalEnv.builder()
                .workingDir(dir)
                .stdoutTty(true)
                .stderrTty(true)
                .putEnv("TERM", "dumb")
                .build();
        RunResult dumbRes = run(dumb, "show", "config");
        assertEquals(ExitCodes.OK, dumbRes.exitCode());
        assertFalse(dumbRes.stdout().contains("\u001B["), dumbRes.stdout());
        assertFalse(dumbRes.stderr().contains("\u001B["), dumbRes.stderr());
        assertTrue(dumbRes.stdout().contains("result: accessible=true (origin: env (TERM=dumb))"), dumbRes.stdout());
        assertTrue(dumbRes.stderr().startsWith("mode: accessible"), dumbRes.stderr());
        assertTrue(dumbRes.stderr().contains("status: "), dumbRes.stderr());
        assertTrue(dumbRes.stderr().contains("next: "), dumbRes.stderr());

        // 50-col TTY uses narrow stacked layout (no header row)
        TerminalEnv narrow = TerminalEnv.builder()
                .workingDir(dir)
                .stdoutTty(true)
                .stderrTty(true)
                .columns(50)
                .build();
        RunResult narrowRes = run(narrow, "show", "config");
        assertEquals(ExitCodes.OK, narrowRes.exitCode());
        assertFalse(narrowRes.stdout().contains("KEY"), narrowRes.stdout());
        assertTrue(narrowRes.stdout().contains("origin:"), narrowRes.stdout());
        for (String line : narrowRes.stdout().split("\n")) {
            assertTrue(DisplayWidth.columns(line) <= 50, "Line exceeded 50 cols: " + line);
        }

        // --plain emits tab-separated records with empty stderr
        RunResult plainRes = run(nonTtyEnv(dir), "show", "config", "--plain");
        assertEquals(ExitCodes.OK, plainRes.exitCode());
        assertEquals("", plainRes.stderr());
        assertTrue(plainRes.stdout().contains("refresh\ttrue\tdefault\n"), plainRes.stdout());

        // -q suppresses stderr status and hints
        RunResult quietRes = run(nonTtyEnv(dir), "show", "config", "-q");
        assertEquals(ExitCodes.OK, quietRes.exitCode());
        assertEquals("", quietRes.stderr());
        assertTrue(quietRes.stdout().contains("refresh"), quietRes.stdout());

        // -o FILE writes stdout data to FILE without ANSI, leaving stdout empty
        Path outFile = dir.resolve("out/config.json");
        RunResult fileRes = run(
                TerminalEnv.builder()
                        .workingDir(dir)
                        .stdoutTty(true)
                        .stderrTty(true)
                        .build(),
                "show",
                "config",
                "--json",
                "-o",
                outFile.toString());
        assertEquals(ExitCodes.OK, fileRes.exitCode());
        assertEquals("", fileRes.stdout());
        assertTrue(Files.isRegularFile(outFile));
        assertEquals("show config", Json.parseObject(Files.readString(outFile)).get("command"));
    }
}
