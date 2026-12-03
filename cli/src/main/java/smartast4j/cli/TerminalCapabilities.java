package smartast4j.cli;

/**
 * Effective per-stream terminal capabilities computed from {@link TerminalEnv} and {@link EffectiveConfig}.
 *
 * <p>Colour decision order (evaluated independently for stdout and stderr):
 * <ol>
 *   <li>{@code --color=always|never} / {@code --no-color} flag or {@code color} config
 *   <li>{@code SMARTAST4J_NO_COLOR} non-empty -&gt; off
 *   <li>{@code NO_COLOR} non-empty -&gt; colour off (bold/faint still allowed on a non-dumb TTY)
 *   <li>{@code FORCE_COLOR} non-empty and {@code != "0"} -&gt; on
 *   <li>{@code TERM=dumb} or stream is not a TTY -&gt; off
 *   <li>otherwise -&gt; ANSI 16 on
 * </ol>
 */
public final class TerminalCapabilities {
    private final boolean stdinTty;
    private final boolean stdoutTty;
    private final boolean stderrTty;
    private final StreamStyle stdoutStyle;
    private final StreamStyle stderrStyle;
    private final boolean accessible;
    private final boolean animationsEnabled;
    private final boolean ascii;
    private final Glyphs glyphs;
    private final int columns;

    private TerminalCapabilities(
            boolean stdinTty,
            boolean stdoutTty,
            boolean stderrTty,
            StreamStyle stdoutStyle,
            StreamStyle stderrStyle,
            boolean accessible,
            boolean animationsEnabled,
            boolean ascii,
            int columns) {
        this.stdinTty = stdinTty;
        this.stdoutTty = stdoutTty;
        this.stderrTty = stderrTty;
        this.stdoutStyle = stdoutStyle;
        this.stderrStyle = stderrStyle;
        this.accessible = accessible;
        this.animationsEnabled = animationsEnabled;
        this.ascii = ascii;
        this.glyphs = Glyphs.forAscii(ascii);
        this.columns = columns;
    }

    public static TerminalCapabilities from(TerminalEnv env, EffectiveConfig config) {
        ColorMode mode = config.colorMode();
        StreamStyle outStyle = resolveStreamStyle(env.stdoutTty(), mode, env);
        StreamStyle errStyle = resolveStreamStyle(env.stderrTty(), mode, env);
        boolean accessible = config.accessible();
        boolean ascii = config.ascii() || !env.utf8() || env.isDumbTerminal();
        boolean animations =
                !accessible && env.stderrTty() && !env.isDumbTerminal() && !"none".equals(config.animations());
        return new TerminalCapabilities(
                env.stdinTty(),
                env.stdoutTty(),
                env.stderrTty(),
                outStyle,
                errStyle,
                accessible,
                animations,
                ascii,
                env.columns());
    }

    static StreamStyle resolveStreamStyle(boolean streamIsTty, ColorMode mode, TerminalEnv env) {
        if (mode == ColorMode.ALWAYS) {
            return new StreamStyle(true, true);
        }
        if (mode == ColorMode.NEVER) {
            return StreamStyle.PLAIN;
        }
        if (env.isEnvSet("SMARTAST4J_NO_COLOR")) {
            return StreamStyle.PLAIN;
        }
        if (env.isEnvSet("NO_COLOR")) {
            // Colour off; bold/faint attributes still allowed on non-dumb TTY.
            return new StreamStyle(false, !env.isDumbTerminal() && streamIsTty);
        }
        String forceColor = env.env("FORCE_COLOR");
        if (forceColor != null && !forceColor.isEmpty() && !"0".equals(forceColor)) {
            return new StreamStyle(true, true);
        }
        if (env.isDumbTerminal() || !streamIsTty) {
            return StreamStyle.PLAIN;
        }
        return new StreamStyle(true, true);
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

    public StreamStyle stdoutStyle() {
        return stdoutStyle;
    }

    public StreamStyle stderrStyle() {
        return stderrStyle;
    }

    public boolean accessible() {
        return accessible;
    }

    public boolean animationsEnabled() {
        return animationsEnabled;
    }

    public boolean ascii() {
        return ascii;
    }

    public Glyphs glyphs() {
        return glyphs;
    }

    public int columns() {
        return columns;
    }

    /** True when interactive narrow-width stacked rendering should be used (TTY and width &lt; 60 columns). */
    public boolean isNarrowTty(boolean fullFlag) {
        return stdoutTty && !fullFlag && columns < 60;
    }
}
