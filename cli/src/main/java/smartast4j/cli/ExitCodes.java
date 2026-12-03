package smartast4j.cli;

/** Standard CLI exit codes defined in the smartast4j CLI contract. */
public final class ExitCodes {
    /** Success, including empty query results or zero lint findings. */
    public static final int OK = 0;

    /** Runtime failure (Gradle indexing failed, I/O error, unreadable graph). */
    public static final int RUNTIME_ERROR = 1;

    /** Usage error (unknown command/flag, missing required flag, conflicting options, invalid config). */
    public static final int USAGE_ERROR = 2;

    /** Lint findings present when {@code --fail-on-findings} is enabled. */
    public static final int FINDINGS = 3;

    /** Target symbol not found or ambiguous. */
    public static final int SYMBOL_ERROR = 4;

    /** Interrupted by {@code SIGINT} (128 + 2). */
    public static final int INTERRUPTED = 130;

    private ExitCodes() {}
}
