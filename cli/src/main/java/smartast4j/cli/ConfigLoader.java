package smartast4j.cli;

import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;

/**
 * Loads and merges CLI settings in unified precedence order:
 * {@code flags > env > project > user > system > default}.
 */
public final class ConfigLoader {
    public static final String PROJECT_CONFIG_FILENAME = ".smartast4j.properties";

    private ConfigLoader() {}

    public static EffectiveConfig load(
            TerminalEnv env, Path projectDir, Map<ConfigKey, String> flagOverrides, List<String> rawConfigPairs) {
        Path resolvedProject = projectDir != null
                ? env.workingDir().resolve(projectDir).toAbsolutePath().normalize()
                : env.workingDir();

        EnumMap<ConfigKey, ConfigValue> resolved = new EnumMap<>(ConfigKey.class);
        for (ConfigKey key : ConfigKey.values()) {
            resolved.put(key, new ConfigValue(key, key.defaultValue(), ConfigOrigin.DEFAULT, null));
        }

        // Lowest file precedence first: system -> user -> project
        applyFile(resolved, env.systemConfigFile(), ConfigOrigin.SYSTEM);
        applyFile(resolved, env.userConfigFile(), ConfigOrigin.USER);
        applyFile(resolved, resolvedProject.resolve(PROJECT_CONFIG_FILENAME), ConfigOrigin.PROJECT);

        // Environment variables
        applyEnv(resolved, env);

        // Explicit CLI flags
        if (flagOverrides != null) {
            for (Map.Entry<ConfigKey, String> entry : flagOverrides.entrySet()) {
                ConfigKey key = entry.getKey();
                String value = validate(key, entry.getValue(), "CLI flag");
                resolved.put(key, new ConfigValue(key, value, ConfigOrigin.FLAG, null));
            }
        }

        // Repeatable -c / --config KEY=VALUE overrides (last one wins, same FLAG tier)
        if (rawConfigPairs != null) {
            for (String pair : rawConfigPairs) {
                int eq = pair.indexOf('=');
                if (eq <= 0 || eq == pair.length() - 1) {
                    throw CliException.usage(
                            "invalid --config entry '" + pair + "'; expected KEY=VALUE",
                            "smartast4j show config --help");
                }
                String rawKey = pair.substring(0, eq);
                String rawVal = pair.substring(eq + 1);
                ConfigKey key = parseKeyOrUsage(rawKey, "--config");
                String value = validate(key, rawVal, "--config " + rawKey);
                resolved.put(key, new ConfigValue(key, value, ConfigOrigin.FLAG, "-c " + key.key()));
            }
        }

        // TERM=dumb auto-enables accessible linear mode unless explicitly overridden by CLI flag.
        if (env.isDumbTerminal() && resolved.get(ConfigKey.ACCESSIBLE).origin() != ConfigOrigin.FLAG) {
            resolved.put(
                    ConfigKey.ACCESSIBLE, new ConfigValue(ConfigKey.ACCESSIBLE, "true", ConfigOrigin.ENV, "TERM=dumb"));
        }

        return new EffectiveConfig(resolvedProject, resolved);
    }

    private static void applyFile(EnumMap<ConfigKey, ConfigValue> target, Path file, ConfigOrigin origin) {
        if (file == null || !Files.isRegularFile(file)) return;
        Properties props = new Properties();
        try (Reader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            props.load(reader);
        } catch (IOException e) {
            throw CliException.runtime("failed to read config file " + file, "check file permissions and syntax", e);
        }
        for (String name : props.stringPropertyNames()) {
            ConfigKey key = parseKeyOrUsage(name, file.toString());
            String value = validate(key, props.getProperty(name), file.toString());
            target.put(key, new ConfigValue(key, value, origin, file.toString()));
        }
    }

    private static void applyEnv(EnumMap<ConfigKey, ConfigValue> target, TerminalEnv env) {
        for (ConfigKey key : ConfigKey.values()) {
            String raw = env.env(key.envVar());
            if (raw != null && !raw.isEmpty()) {
                String value = validate(key, raw, key.envVar());
                target.put(key, new ConfigValue(key, value, ConfigOrigin.ENV, key.envVar()));
            }
        }
    }

    private static ConfigKey parseKeyOrUsage(String rawKey, String source) {
        try {
            return ConfigKey.parseKey(rawKey);
        } catch (IllegalArgumentException e) {
            throw CliException.usage(e.getMessage() + " in " + source, "smartast4j show config");
        }
    }

    private static String validate(ConfigKey key, String rawValue, String source) {
        try {
            return key.normalize(rawValue);
        } catch (IllegalArgumentException e) {
            throw CliException.usage(e.getMessage() + " (from " + source + ")", "smartast4j show config");
        }
    }
}
