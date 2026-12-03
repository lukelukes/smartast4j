package smartast4j.cli;

/**
 * Per-stream ANSI 16 semantic styling following the user's terminal palette (SGR 39/49 default fg/bg).
 *
 * <p>Avoids truecolor, painted backgrounds, blue, yellow, and bright-black so output stays readable on both light and
 * dark terminal themes.
 */
public final class StreamStyle {
    public static final StreamStyle PLAIN = new StreamStyle(false, false);

    private static final String RESET = "\u001B[0m";
    private static final String BOLD = "\u001B[1m";
    private static final String FAINT = "\u001B[2m";
    private static final String NORMAL_INTENSITY = "\u001B[22m";
    private static final String FG_DEFAULT = "\u001B[39m";
    private static final String FG_RED = "\u001B[31m";
    private static final String FG_GREEN = "\u001B[32m";
    private static final String FG_MAGENTA = "\u001B[35m";
    private static final String FG_CYAN = "\u001B[36m";
    private static final String BOLD_RED = "\u001B[1;31m";
    private static final String BOLD_MAGENTA = "\u001B[1;35m";

    private final boolean colorEnabled;
    private final boolean stylingEnabled;

    public StreamStyle(boolean colorEnabled, boolean stylingEnabled) {
        this.colorEnabled = colorEnabled;
        this.stylingEnabled = stylingEnabled;
    }

    public boolean colorEnabled() {
        return colorEnabled;
    }

    public boolean stylingEnabled() {
        return stylingEnabled;
    }

    public String header(String text) {
        return stylingEnabled ? BOLD + text + RESET : text;
    }

    public String columnHeader(String text) {
        return stylingEnabled ? BOLD + text + RESET : text;
    }

    public String symbol(String text) {
        return colorEnabled ? FG_CYAN + text + FG_DEFAULT : text;
    }

    public String muted(String text) {
        return stylingEnabled ? FAINT + text + NORMAL_INTENSITY : text;
    }

    public String success(String text) {
        return colorEnabled ? FG_GREEN + text + FG_DEFAULT : text;
    }

    public String warning(String text) {
        if (colorEnabled && stylingEnabled) return BOLD_MAGENTA + text + RESET;
        if (colorEnabled) return FG_MAGENTA + text + FG_DEFAULT;
        if (stylingEnabled) return BOLD + text + RESET;
        return text;
    }

    public String error(String text) {
        if (colorEnabled && stylingEnabled) return BOLD_RED + text + RESET;
        if (colorEnabled) return FG_RED + text + FG_DEFAULT;
        if (stylingEnabled) return BOLD + text + RESET;
        return text;
    }
}
