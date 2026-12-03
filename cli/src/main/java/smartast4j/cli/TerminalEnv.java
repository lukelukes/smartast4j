package smartast4j.cli;

import org.jline.terminal.Terminal;
import org.jline.terminal.TerminalBuilder;
import org.jline.terminal.spi.SystemStream;
import org.jline.terminal.spi.TerminalProvider;

import java.io.IOException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Immutable snapshot of process environment, per-stream TTY state, terminal width, locale, and standard config paths.
 *
 * <p>Tests build synthetic instances via {@link #builder()} without mutating process globals.
 */
public final class TerminalEnv {
    public static final int DEFAULT_COLUMNS = 80;

    private final Map<String, String> env;
    private final Path workingDir;
    private final Path userConfigFile;
    private final Path systemConfigFile;
    private final Path cacheDir;
    private final boolean stdinTty;
    private final boolean stdoutTty;
    private final boolean stderrTty;
    private final int columns;
    private final boolean utf8;

    private TerminalEnv(Builder b) {
        this.env = Collections.unmodifiableMap(new LinkedHashMap<>(b.env));
        this.workingDir = b.workingDir;
        this.userConfigFile = b.userConfigFile;
        this.systemConfigFile = b.systemConfigFile;
        this.cacheDir = b.cacheDir;
        this.stdinTty = b.stdinTty;
        this.stdoutTty = b.stdoutTty;
        this.stderrTty = b.stderrTty;
        this.columns = b.columns > 0 ? b.columns : DEFAULT_COLUMNS;
        this.utf8 = b.utf8;
    }

    /** Detects real terminal capabilities per stream via JLine without relying on {@link System#console()}. */
    public static TerminalEnv detect() {
        Map<String, String> env = System.getenv();
        boolean inTty = isSystemStreamTty(SystemStream.Input);
        boolean outTty = isSystemStreamTty(SystemStream.Output);
        boolean errTty = isSystemStreamTty(SystemStream.Error);
        int cols = detectColumns(env, outTty || errTty);
        boolean utf8 = detectUtf8(env);
        Path cwd = Path.of("").toAbsolutePath().normalize();
        Path home = Path.of(System.getProperty("user.home", "."));
        Path userCfg = resolveUserConfigFile(env, home);
        Path cacheDir = resolveCacheDir(env, home);
        Path sysCfg = Path.of("/etc/smartast4j/config.properties");
        return builder()
                .env(env)
                .workingDir(cwd)
                .userConfigFile(userCfg)
                .systemConfigFile(sysCfg)
                .cacheDir(cacheDir)
                .stdinTty(inTty)
                .stdoutTty(outTty)
                .stderrTty(errTty)
                .columns(cols)
                .utf8(utf8)
                .build();
    }

    public static Path resolveUserConfigFile(Map<String, String> env, Path userHome) {
        String xdg = env.get("XDG_CONFIG_HOME");
        Path base = (xdg != null && !xdg.isBlank()) ? Path.of(xdg) : userHome.resolve(".config");
        return base.resolve("smartast4j").resolve("config.properties");
    }

    public static Path resolveCacheDir(Map<String, String> env, Path userHome) {
        String xdg = env.get("XDG_CACHE_HOME");
        Path base = (xdg != null && !xdg.isBlank()) ? Path.of(xdg) : userHome.resolve(".cache");
        return base.resolve("smartast4j");
    }

    public static Builder builder() {
        return new Builder();
    }

    public Map<String, String> env() {
        return env;
    }

    public String env(String name) {
        return env.get(name);
    }

    public boolean isEnvSet(String name) {
        String v = env.get(name);
        return v != null && !v.isEmpty();
    }

    public boolean isDumbTerminal() {
        String term = env.get("TERM");
        return term != null && term.equalsIgnoreCase("dumb");
    }

    public Path workingDir() {
        return workingDir;
    }

    public Path userConfigFile() {
        return userConfigFile;
    }

    public Path systemConfigFile() {
        return systemConfigFile;
    }

    public Path cacheDir() {
        if (cacheDir != null) return cacheDir;
        return resolveCacheDir(env, Path.of(System.getProperty("user.home", ".")));
    }

    public boolean stdinTty() {
        return stdinTty;
    }

    public boolean stdoutTty() {
        return stdoutTty;
    }

    public boolean stderrTty() {
        return stderrTty;
    }

    public int columns() {
        return columns;
    }

    public boolean utf8() {
        return utf8;
    }

    private static boolean isSystemStreamTty(SystemStream stream) {
        try {
            TerminalProvider provider = TerminalProvider.load("exec");
            return provider.isSystemStream(stream);
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static int detectColumns(Map<String, String> env, boolean anyOutputTty) {
        String colsEnv = env.get("COLUMNS");
        if (colsEnv != null && !colsEnv.isBlank()) {
            try {
                int parsed = Integer.parseInt(colsEnv.trim());
                if (parsed > 0) return parsed;
            } catch (NumberFormatException ignored) {
                // fall through to terminal probe
            }
        }
        if (!anyOutputTty) return DEFAULT_COLUMNS;
        try (Terminal terminal =
                TerminalBuilder.builder().system(true).dumb(false).build()) {
            int width = terminal.getWidth();
            return width > 0 ? width : DEFAULT_COLUMNS;
        } catch (IOException | RuntimeException ignored) {
            return DEFAULT_COLUMNS;
        }
    }

    static boolean detectUtf8(Map<String, String> env) {
        for (String var : new String[] {"LC_ALL", "LC_CTYPE", "LANG"}) {
            String value = env.get(var);
            if (value != null && !value.isBlank()) {
                String lower = value.toLowerCase(Locale.ROOT);
                return lower.contains("utf-8") || lower.contains("utf8");
            }
        }
        return StandardCharsets.UTF_8.equals(Charset.defaultCharset());
    }

    public static final class Builder {
        private final Map<String, String> env = new LinkedHashMap<>();
        private Path workingDir = Path.of(".").toAbsolutePath().normalize();
        private Path userConfigFile;
        private Path systemConfigFile;
        private Path cacheDir;
        private boolean stdinTty;
        private boolean stdoutTty;
        private boolean stderrTty;
        private int columns = DEFAULT_COLUMNS;
        private boolean utf8 = true;

        public Builder env(Map<String, String> values) {
            this.env.clear();
            if (values != null) this.env.putAll(values);
            return this;
        }

        public Builder putEnv(String key, String value) {
            if (value == null) this.env.remove(key);
            else this.env.put(key, value);
            return this;
        }

        public Builder workingDir(Path workingDir) {
            this.workingDir = workingDir;
            return this;
        }

        public Builder userConfigFile(Path userConfigFile) {
            this.userConfigFile = userConfigFile;
            return this;
        }

        public Builder systemConfigFile(Path systemConfigFile) {
            this.systemConfigFile = systemConfigFile;
            return this;
        }

        public Builder cacheDir(Path cacheDir) {
            this.cacheDir = cacheDir;
            return this;
        }

        public Builder stdinTty(boolean stdinTty) {
            this.stdinTty = stdinTty;
            return this;
        }

        public Builder stdoutTty(boolean stdoutTty) {
            this.stdoutTty = stdoutTty;
            return this;
        }

        public Builder stderrTty(boolean stderrTty) {
            this.stderrTty = stderrTty;
            return this;
        }

        public Builder columns(int columns) {
            this.columns = columns;
            return this;
        }

        public Builder utf8(boolean utf8) {
            this.utf8 = utf8;
            return this;
        }

        public TerminalEnv build() {
            return new TerminalEnv(this);
        }
    }
}
