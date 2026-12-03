package smartast4j.cli;

import picocli.CommandLine.Option;
import picocli.CommandLine.ScopeType;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * Global CLI options inherited by every subcommand (accepted before or after subcommands; last flag wins).
 */
public final class GlobalOptions {
    @Option(
            names = {"-p", "--project"},
            scope = ScopeType.INHERIT,
            paramLabel = "<DIR>",
            description = "Project root directory (default: current directory).")
    private Path projectDir;

    @Option(
            names = "--refresh",
            negatable = true,
            scope = ScopeType.INHERIT,
            description = "Auto-run Gradle when the index is stale (default: true).")
    private Boolean refresh;

    @Option(names = "--json", scope = ScopeType.INHERIT, description = "Emit machine-readable JSON on stdout.")
    private boolean json;

    @Option(
            names = "--plain",
            scope = ScopeType.INHERIT,
            description = "Emit undecorated tab-separated records on stdout.")
    private boolean plain;

    @Option(names = "--full", scope = ScopeType.INHERIT, description = "Disable TTY column truncation.")
    private Boolean full;

    @Option(
            names = {"-o", "--output"},
            scope = ScopeType.INHERIT,
            paramLabel = "<FILE>",
            description = "Write stdout data to FILE ('-' means stdout).")
    private String output;

    @Option(
            names = {"-q", "--quiet"},
            scope = ScopeType.INHERIT,
            description = "Suppress status and hints on stderr; errors only.")
    private Boolean quiet;

    @Option(
            names = "--verbose",
            scope = ScopeType.INHERIT,
            description = "Print step timings, index paths, and Gradle command on stderr.")
    private Boolean verbose;

    @Option(
            names = {"-d", "--debug"},
            scope = ScopeType.INHERIT,
            description = "Print full stack traces and raw Gradle output on stderr.")
    private Boolean debug;

    private String colorMode;

    @Option(
            names = "--color",
            scope = ScopeType.INHERIT,
            paramLabel = "<auto|always|never>",
            description = "Control ANSI colour per stream (auto, always, never).")
    public void setColor(String value) {
        this.colorMode = ColorMode.parse(value).label();
    }

    @Option(names = "--no-color", scope = ScopeType.INHERIT, description = "Alias for --color=never.")
    public void setNoColor(boolean noColor) {
        if (noColor) {
            this.colorMode = ColorMode.NEVER.label();
        }
    }

    @Option(names = "--no-input", scope = ScopeType.INHERIT, description = "Never prompt for interactive input.")
    private boolean noInput;

    @Option(
            names = "--accessible",
            negatable = true,
            scope = ScopeType.INHERIT,
            description = "Linear screen-reader mode (auto-enabled under TERM=dumb).")
    private Boolean accessible;

    @Option(
            names = {"-c", "--config"},
            scope = ScopeType.INHERIT,
            paramLabel = "<KEY=VALUE>",
            description = "Override any config key for this invocation (repeatable).")
    private List<String> configOverrides = new ArrayList<>();

    public Path projectDir() {
        return projectDir;
    }

    public boolean json() {
        return json;
    }

    public boolean plain() {
        return plain;
    }

    public String output() {
        return output;
    }

    public boolean noInput() {
        return noInput;
    }

    public boolean debugFlag() {
        return Boolean.TRUE.equals(debug);
    }

    public Boolean accessibleFlag() {
        return accessible;
    }

    public List<String> configOverrides() {
        return configOverrides;
    }

    public void validateCombinations() {
        if (json && plain) {
            throw CliException.usage(
                    "conflicting options: --json and --plain cannot be used together", "pass either --json or --plain");
        }
    }

    public Map<ConfigKey, String> toFlagOverrides() {
        EnumMap<ConfigKey, String> map = new EnumMap<>(ConfigKey.class);
        if (refresh != null) map.put(ConfigKey.REFRESH, refresh.toString());
        if (colorMode != null) map.put(ConfigKey.COLOR, colorMode);
        if (accessible != null) map.put(ConfigKey.ACCESSIBLE, accessible.toString());
        if (full != null) map.put(ConfigKey.FULL, full.toString());
        if (quiet != null) map.put(ConfigKey.QUIET, quiet.toString());
        if (verbose != null) map.put(ConfigKey.VERBOSE, verbose.toString());
        if (debug != null) map.put(ConfigKey.DEBUG, debug.toString());
        return map;
    }
}
