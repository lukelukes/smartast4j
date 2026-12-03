package smartast4j.cli;

import java.util.Arrays;
import java.util.Locale;
import java.util.stream.Collectors;

/** All configurable CLI settings, their environment variable names, defaults, and value validation. */
public enum ConfigKey {
    REFRESH("refresh", "SMARTAST4J_REFRESH", "true", ValueType.BOOLEAN),
    COLOR("color", "SMARTAST4J_COLOR", "auto", ValueType.COLOR_MODE),
    ACCESSIBLE("accessible", "SMARTAST4J_ACCESSIBLE", "false", ValueType.BOOLEAN),
    ANIMATIONS("animations", "SMARTAST4J_ANIMATIONS", "auto", ValueType.ANIMATIONS),
    HINTS("hints", "SMARTAST4J_HINTS", "true", ValueType.BOOLEAN),
    FULL("full", "SMARTAST4J_FULL", "false", ValueType.BOOLEAN),
    QUIET("quiet", "SMARTAST4J_QUIET", "false", ValueType.BOOLEAN),
    VERBOSE("verbose", "SMARTAST4J_VERBOSE", "false", ValueType.BOOLEAN),
    DEBUG("debug", "SMARTAST4J_DEBUG", "false", ValueType.BOOLEAN),
    ASCII("ascii", "SMARTAST4J_ASCII", "false", ValueType.BOOLEAN),
    TESTS("tests", "SMARTAST4J_TESTS", "false", ValueType.BOOLEAN),
    FAIL_ON_FINDINGS("failOnFindings", "SMARTAST4J_FAIL_ON_FINDINGS", "false", ValueType.BOOLEAN);

    private enum ValueType {
        BOOLEAN,
        COLOR_MODE,
        ANIMATIONS
    }

    private final String key;
    private final String envVar;
    private final String defaultValue;
    private final ValueType type;

    ConfigKey(String key, String envVar, String defaultValue, ValueType type) {
        this.key = key;
        this.envVar = envVar;
        this.defaultValue = defaultValue;
        this.type = type;
    }

    public String key() {
        return key;
    }

    public String envVar() {
        return envVar;
    }

    public String defaultValue() {
        return defaultValue;
    }

    /** Normalizes and validates a raw setting value, throwing {@link IllegalArgumentException} on invalid values. */
    public String normalize(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new IllegalArgumentException("config key '" + key + "' requires a non-empty value");
        }
        String trimmed = raw.trim();
        return switch (type) {
            case BOOLEAN -> Boolean.toString(parseBoolean(key, trimmed));
            case COLOR_MODE -> ColorMode.parse(trimmed).label();
            case ANIMATIONS -> parseAnimations(trimmed);
        };
    }

    public static ConfigKey parseKey(String rawKey) {
        if (rawKey == null || rawKey.isBlank()) {
            throw new IllegalArgumentException("config key must not be empty");
        }
        String normalized =
                rawKey.trim().toLowerCase(Locale.ROOT).replace("-", "").replace("_", "");
        for (ConfigKey candidate : values()) {
            String candidateNorm = candidate.key.toLowerCase(Locale.ROOT);
            if (candidateNorm.equals(normalized)) {
                return candidate;
            }
        }
        String valid = Arrays.stream(values()).map(ConfigKey::key).collect(Collectors.joining(", "));
        throw new IllegalArgumentException("unknown config key '" + rawKey + "' (valid keys: " + valid + ")");
    }

    private static boolean parseBoolean(String key, String raw) {
        return switch (raw.toLowerCase(Locale.ROOT)) {
            case "true", "1", "yes", "on" -> true;
            case "false", "0", "no", "off" -> false;
            default ->
                throw new IllegalArgumentException(
                        "invalid boolean value '" + raw + "' for '" + key + "' (expected true/false or 1/0)");
        };
    }

    private static String parseAnimations(String raw) {
        return switch (raw.toLowerCase(Locale.ROOT)) {
            case "auto", "none" -> raw.toLowerCase(Locale.ROOT);
            default ->
                throw new IllegalArgumentException(
                        "invalid animations value '" + raw + "' (expected one of: auto, none)");
        };
    }
}
