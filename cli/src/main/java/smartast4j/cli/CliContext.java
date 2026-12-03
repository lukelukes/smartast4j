package smartast4j.cli;

import java.io.IOException;
import java.io.PrintWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Per-invocation execution context uniting terminal environment, resolved configuration, capabilities, and strict
 * stdout/stderr stream separation (including {@code -o}/{@code --output FILE}).
 */
public final class CliContext {
    public static final int JSON_SCHEMA_VERSION = 1;

    private final TerminalEnv env;
    private final GlobalOptions options;
    private final PrintWriter stdout;
    private final PrintWriter stderr;
    private EffectiveConfig config;
    private TerminalCapabilities capabilities;
    private boolean announcedAccessible;

    public CliContext(TerminalEnv env, GlobalOptions options, PrintWriter stdout, PrintWriter stderr) {
        this.env = env;
        this.options = options;
        this.stdout = stdout;
        this.stderr = stderr;
    }

    public TerminalEnv env() {
        return env;
    }

    public GlobalOptions options() {
        return options;
    }

    public PrintWriter stdout() {
        return stdout;
    }

    public PrintWriter stderr() {
        return stderr;
    }

    public EffectiveConfig config() {
        if (config == null) {
            options.validateCombinations();
            config = ConfigLoader.load(env, options.projectDir(), options.toFlagOverrides(), options.configOverrides());
        }
        return config;
    }

    public TerminalCapabilities capabilities() {
        if (capabilities == null) {
            capabilities = TerminalCapabilities.from(env, config());
        }
        return capabilities;
    }

    /** True when data is being directed to a file via {@code -o/--output} rather than stdout. */
    public boolean writingToFile() {
        String out = options.output();
        return out != null && !out.isBlank() && !"-".equals(out);
    }

    /** Effective style for the data output destination (always plain when writing to a file, JSON, or plain mode). */
    public StreamStyle dataStyle() {
        if (writingToFile()
                || options.json()
                || options.plain()
                || capabilities().accessible()) {
            return StreamStyle.PLAIN;
        }
        return capabilities().stdoutStyle();
    }

    /** True when data lines should be truncated for interactive TTY width. */
    public boolean shouldTruncateData() {
        return !writingToFile()
                && !options.json()
                && !options.plain()
                && !capabilities().accessible()
                && capabilities().stdoutTty()
                && !config().full();
    }

    /** Writes command result data either to stdout or to {@code -o/--output FILE}. */
    public void writeData(String content) {
        if (!writingToFile()) {
            stdout.print(content);
            stdout.flush();
            return;
        }
        Path target =
                env.workingDir().resolve(options.output()).toAbsolutePath().normalize();
        try {
            Path parent = target.getParent();
            if (parent != null) Files.createDirectories(parent);
            Files.writeString(target, content, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw CliException.runtime("failed to write output file " + target, "check path and permissions", e);
        }
    }

    /** Emits the one-time accessible mode banner on interactive stderr when linear mode is active. */
    public void announceAccessibleIfNeeded() {
        if (announcedAccessible) return;
        TerminalCapabilities caps = capabilities();
        if (caps.accessible() && caps.stderrTty() && !config().quiet() && !options.json() && !options.plain()) {
            announcedAccessible = true;
            stderr.println("mode: accessible");
        }
    }

    /** Emits a completion status line on stderr (suppressed in quiet, json, and plain modes). */
    public void printStatusSuccess(String message) {
        if (suppressStderrChatter()) return;
        TerminalCapabilities caps = capabilities();
        if (caps.accessible()) {
            stderr.println("status: " + message);
        } else if (caps.stderrTty()) {
            stderr.println(caps.stderrStyle().success(caps.glyphs().ok()) + " " + message);
        } else {
            stderr.println(message);
        }
    }

    /** Emits a single copy-pasteable {@code Next:} hint on stderr when hints are enabled. */
    public void printNextHint(String command) {
        if (suppressStderrChatter() || !config().hints()) return;
        TerminalCapabilities caps = capabilities();
        if (caps.accessible()) {
            stderr.println("next: " + command);
        } else {
            stderr.println("Next: " + command);
        }
    }

    private boolean suppressStderrChatter() {
        return config().quiet() || options.json() || options.plain();
    }
}
