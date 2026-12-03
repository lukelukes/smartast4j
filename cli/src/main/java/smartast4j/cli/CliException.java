package smartast4j.cli;

import java.util.List;
import java.util.Map;

/** Structured CLI exception carrying an exit code, machine error code, remedy hint, and optional candidates. */
public final class CliException extends RuntimeException {
    private final int exitCode;
    private final String errorCode;
    private final String remedy;
    private final List<Map<String, Object>> candidates;

    public CliException(int exitCode, String errorCode, String message) {
        this(exitCode, errorCode, message, null, List.of(), null);
    }

    public CliException(int exitCode, String errorCode, String message, String remedy) {
        this(exitCode, errorCode, message, remedy, List.of(), null);
    }

    public CliException(int exitCode, String errorCode, String message, String remedy, Throwable cause) {
        this(exitCode, errorCode, message, remedy, List.of(), cause);
    }

    public CliException(
            int exitCode,
            String errorCode,
            String message,
            String remedy,
            List<Map<String, Object>> candidates,
            Throwable cause) {
        super(message, cause);
        this.exitCode = exitCode;
        this.errorCode = errorCode;
        this.remedy = remedy;
        this.candidates = candidates == null ? List.of() : List.copyOf(candidates);
    }

    public static CliException usage(String message, String remedy) {
        return new CliException(ExitCodes.USAGE_ERROR, "usage_error", message, remedy);
    }

    public static CliException runtime(String message, String remedy, Throwable cause) {
        return new CliException(ExitCodes.RUNTIME_ERROR, "runtime_error", message, remedy, cause);
    }

    public int exitCode() {
        return exitCode;
    }

    public String errorCode() {
        return errorCode;
    }

    public String remedy() {
        return remedy;
    }

    public List<Map<String, Object>> candidates() {
        return candidates;
    }
}
