package smartast4j.cli;

import java.nio.file.Path;
import java.util.Collection;
import java.util.Collections;
import java.util.EnumMap;
import java.util.Map;

/** Resolved settings after applying precedence {@code flags > env > project > user > system > default}. */
public final class EffectiveConfig {
    private final Path projectDir;
    private final Map<ConfigKey, ConfigValue> values;

    public EffectiveConfig(Path projectDir, Map<ConfigKey, ConfigValue> values) {
        this.projectDir = projectDir;
        EnumMap<ConfigKey, ConfigValue> copy = new EnumMap<>(ConfigKey.class);
        copy.putAll(values);
        this.values = Collections.unmodifiableMap(copy);
    }

    public Path projectDir() {
        return projectDir;
    }

    public ConfigValue get(ConfigKey key) {
        return values.get(key);
    }

    public Collection<ConfigValue> all() {
        return values.values();
    }

    public boolean refresh() {
        return Boolean.parseBoolean(values.get(ConfigKey.REFRESH).value());
    }

    public ColorMode colorMode() {
        return ColorMode.parse(values.get(ConfigKey.COLOR).value());
    }

    public boolean accessible() {
        return Boolean.parseBoolean(values.get(ConfigKey.ACCESSIBLE).value());
    }

    public String animations() {
        return values.get(ConfigKey.ANIMATIONS).value();
    }

    public boolean hints() {
        return Boolean.parseBoolean(values.get(ConfigKey.HINTS).value());
    }

    public boolean full() {
        return Boolean.parseBoolean(values.get(ConfigKey.FULL).value());
    }

    public boolean quiet() {
        return Boolean.parseBoolean(values.get(ConfigKey.QUIET).value());
    }

    public boolean verbose() {
        return Boolean.parseBoolean(values.get(ConfigKey.VERBOSE).value());
    }

    public boolean debug() {
        return Boolean.parseBoolean(values.get(ConfigKey.DEBUG).value());
    }

    public boolean ascii() {
        return Boolean.parseBoolean(values.get(ConfigKey.ASCII).value());
    }

    public boolean tests() {
        return Boolean.parseBoolean(values.get(ConfigKey.TESTS).value());
    }

    public boolean failOnFindings() {
        return Boolean.parseBoolean(values.get(ConfigKey.FAIL_ON_FINDINGS).value());
    }
}
