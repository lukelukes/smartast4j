package smartast4j.cli;

/** Status glyphs with clean ASCII fallback for non-UTF-8 locales, {@code TERM=dumb}, or {@code SMARTAST4J_ASCII=1}. */
public record Glyphs(String ok, String fail, String warn, String busy, String ellipsis) {
    public static final Glyphs UTF8 = new Glyphs("✓", "✗", "!", "⠋", "…");
    public static final Glyphs ASCII = new Glyphs("ok", "FAIL", "warn", "run", "...");

    public static Glyphs forAscii(boolean ascii) {
        return ascii ? ASCII : UTF8;
    }
}
