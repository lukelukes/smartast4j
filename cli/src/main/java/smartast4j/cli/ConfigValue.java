package smartast4j.cli;

/** Resolved value for a {@link ConfigKey} together with its {@link ConfigOrigin} and optional source detail. */
public record ConfigValue(ConfigKey key, String value, ConfigOrigin origin, String source) {
    public String originDisplay() {
        return (source == null || source.isBlank()) ? origin.label() : origin.label() + " (" + source + ")";
    }
}
