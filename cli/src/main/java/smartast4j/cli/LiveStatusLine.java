package smartast4j.cli;

import java.io.PrintWriter;

/**
 * Single bounded live status line on TTY stderr, degrading cleanly to plain milestone lines when stderr is not a TTY,
 * when {@code --accessible} is enabled, or when reduced motion is requested.
 */
final class LiveStatusLine {
    private static final String[] UTF8_SPINNER = {"⠋", "⠙", "⠹", "⠸", "⠼", "⠴", "⠦", "⠧", "⠇", "⠏"};
    private static final String HIDE_CURSOR = "\u001B[?25l";
    private static final String SHOW_CURSOR = "\u001B[?25h";
    private static final String CLEAR_LINE = "\r\u001B[K";

    private final PrintWriter stderr;
    private final TerminalCapabilities caps;
    private final boolean suppressed;
    private int frame;
    private boolean activeTtyLine;
    private boolean cursorHidden;
    private boolean announcedStart;

    LiveStatusLine(PrintWriter stderr, TerminalCapabilities caps, boolean suppressed) {
        this.stderr = stderr;
        this.caps = caps;
        this.suppressed = suppressed;
    }

    /** Emits initial non-TTY / accessible start milestone (TTY live redraws wait for the 1s threshold). */
    synchronized void start(String message) {
        if (suppressed || announcedStart) return;
        announcedStart = true;
        if (caps.accessible()) {
            stderr.println("status: " + message);
            stderr.flush();
        } else if (!caps.stderrTty() || !caps.animationsEnabled()) {
            stderr.println(message);
            stderr.flush();
        }
    }

    /** Updates the single live line on an animated TTY stderr, clamped to terminal width. */
    synchronized void tick(String message, long elapsedMillis) {
        if (suppressed || !caps.stderrTty() || !caps.animationsEnabled() || caps.accessible()) {
            return;
        }
        String glyph = caps.ascii() ? caps.glyphs().busy() : UTF8_SPINNER[frame++ % UTF8_SPINNER.length];
        String line = glyph + " " + message + " " + formatElapsed(elapsedMillis);
        String clamped = DisplayWidth.truncateEnd(
                line, Math.max(20, caps.columns() - 1), caps.glyphs().ellipsis());
        if (!cursorHidden) {
            stderr.print(HIDE_CURSOR);
            cursorHidden = true;
        }
        stderr.print(CLEAR_LINE + clamped);
        stderr.flush();
        activeTtyLine = true;
    }

    /** Records a completed module milestone on non-TTY / accessible stderr (TTY updates on next tick). */
    synchronized void moduleCompleted(String moduleName, int completedCount) {
        if (suppressed) return;
        if (caps.accessible()) {
            stderr.println("status: indexed " + moduleName + " (" + completedCount + ")");
            stderr.flush();
        } else if (!caps.stderrTty()) {
            stderr.println("[" + moduleName + "] indexed (" + completedCount + ")");
            stderr.flush();
        }
    }

    /** Clears any live TTY line and restores cursor visibility. */
    synchronized void clear() {
        if (activeTtyLine) {
            stderr.print(CLEAR_LINE);
            activeTtyLine = false;
        }
        if (cursorHidden) {
            stderr.print(SHOW_CURSOR);
            cursorHidden = false;
        }
        stderr.flush();
    }

    /** Cleans up live line and cursor on interruption and emits the interrupted diagnostic. */
    synchronized void interrupt() {
        clear();
        if (caps.accessible()) {
            stderr.println("error: interrupted");
        } else {
            stderr.println(caps.stderrStyle().error("smartast4j:") + " interrupted");
        }
        stderr.flush();
    }

    static String formatElapsed(long elapsedMillis) {
        long seconds = Math.max(0, elapsedMillis / 1000);
        long mins = seconds / 60;
        long secs = seconds % 60;
        return mins + ":" + (secs < 10 ? "0" : "") + secs;
    }
}
