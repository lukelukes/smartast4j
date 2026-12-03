package smartast4j.cli;

import java.util.Locale;

/** Colour mode controlling per-stream ANSI 16 emission. */
public enum ColorMode {
    AUTO("auto"),
    ALWAYS("always"),
    NEVER("never");

    private final String label;

    ColorMode(String label) {
        this.label = label;
    }

    public String label() {
        return label;
    }

    public static ColorMode parse(String raw) {
        if (raw == null) {
            throw new IllegalArgumentException("color mode must be one of: auto, always, never");
        }
        return switch (raw.trim().toLowerCase(Locale.ROOT)) {
            case "auto" -> AUTO;
            case "always" -> ALWAYS;
            case "never" -> NEVER;
            default ->
                throw new IllegalArgumentException(
                        "invalid color mode '" + raw + "' (expected one of: auto, always, never)");
        };
    }

    @Override
    public String toString() {
        return label;
    }
}
