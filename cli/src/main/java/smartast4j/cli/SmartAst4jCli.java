package smartast4j.cli;

import picocli.CommandLine;
import picocli.CommandLine.Command;
import picocli.CommandLine.Mixin;
import picocli.CommandLine.Model.CommandSpec;
import picocli.CommandLine.ParameterException;
import picocli.CommandLine.Spec;
import picocli.CommandLine.UnmatchedArgumentException;
import smartast4j.core.Json;

import java.io.PrintWriter;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;

/**
 * Root {@code smartast4j} command following strict verb-noun grammar, per-stream separation, and documented exit codes.
 */
@Command(
        name = "smartast4j",
        description = "Semantic code search and dead-code analysis for Java projects.",
        versionProvider = VersionProvider.class,
        subcommands = {ShowCommand.class, BuildCommand.class, CleanCommand.class},
        headerHeading = "Examples:%n",
        header = {
            "  smartast4j build index",
            "  smartast4j show index",
            "  smartast4j clean index --dry-run",
            "  smartast4j show config --json",
            ""
        },
        synopsisHeading = "Usage: ",
        descriptionHeading = "%n",
        optionListHeading = "%nGlobal Options:%n",
        commandListHeading = "%nCommands:%n",
        mixinStandardHelpOptions = false)
public final class SmartAst4jCli implements Callable<Integer> {
    @CommandLine.Option(
            names = {"-h", "--help"},
            usageHelp = true,
            scope = CommandLine.ScopeType.INHERIT,
            description = "Print examples-first help to stdout and exit 0.")
    private boolean helpRequested;

    @CommandLine.Option(
            names = "--version",
            versionHelp = true,
            description = "Print smartast4j version to stdout and exit 0.")
    private boolean versionRequested;

    @Mixin
    private GlobalOptions globalOptions = new GlobalOptions();

    @Spec
    private CommandSpec spec;

    private CliContext context;
    private PrintWriter stderr;

    public CliContext context() {
        return context;
    }

    public PrintWriter stderr() {
        return stderr;
    }

    @Override
    public Integer call() {
        spec.commandLine().usage(stderr);
        return ExitCodes.USAGE_ERROR;
    }

    /** Executes the CLI in-process with explicit {@link TerminalEnv} and separate stdout/stderr writers. */
    public static int run(String[] args, TerminalEnv env, PrintWriter stdout, PrintWriter stderr) {
        SmartAst4jCli root = new SmartAst4jCli();
        root.stderr = stderr;
        root.context = new CliContext(env, root.globalOptions, stdout, stderr);

        CommandLine cmd = new CommandLine(root);
        cmd.setOut(stdout);
        cmd.setErr(stderr);
        cmd.setOverwrittenOptionsAllowed(true);
        cmd.setColorScheme(CommandLine.Help.defaultColorScheme(CommandLine.Help.Ansi.OFF));
        cmd.setParameterExceptionHandler(
                (ex, parseArgs) -> handleParameterException(ex, parseArgs, root, env, stdout, stderr));
        cmd.setExecutionExceptionHandler(
                (ex, commandLine, parseResult) -> handleExecutionException(ex, commandLine, root, env, stdout, stderr));

        int exit = cmd.execute(args);
        stdout.flush();
        stderr.flush();
        return exit;
    }

    private static int handleParameterException(
            ParameterException ex,
            String[] rawArgs,
            SmartAst4jCli root,
            TerminalEnv env,
            PrintWriter stdout,
            PrintWriter stderr) {
        CommandLine failedCmd = ex.getCommandLine();
        String cmdName = failedCmd.getCommandSpec().qualifiedName(" ");
        String message = normalizeMessage(ex.getMessage());
        String suggestion = extractSuggestion(ex);
        String remedy = suggestion != null ? suggestion : "Try '" + cmdName + " --help'";

        if (isJsonRequested(root.globalOptions, rawArgs)) {
            writeJsonError(stdout, "usage_error", message, remedy, List.of());
            return ExitCodes.USAGE_ERROR;
        }

        boolean accessible = isAccessibleFallback(root.globalOptions, env, rawArgs);
        StreamStyle errStyle = resolveErrorStyle(root.globalOptions, env, rawArgs);

        if (accessible) {
            stderr.println("error: " + message);
            stderr.println("next: " + remedy);
        } else {
            stderr.println(errStyle.error("smartast4j:") + " " + message);
            stderr.println(failedCmd
                    .getUsageMessage(CommandLine.Help.Ansi.OFF)
                    .lines()
                    .findFirst()
                    .orElse(""));
            if (suggestion != null) {
                stderr.println(suggestion);
            }
            stderr.println("Try '" + cmdName + " --help'");
        }
        return ExitCodes.USAGE_ERROR;
    }

    private static int handleExecutionException(
            Exception ex,
            CommandLine failedCmd,
            SmartAst4jCli root,
            TerminalEnv env,
            PrintWriter stdout,
            PrintWriter stderr) {
        CliException cliEx = ex instanceof CliException ce
                ? ce
                : CliException.runtime(
                        normalizeMessage(
                                ex.getMessage() != null
                                        ? ex.getMessage()
                                        : ex.getClass().getSimpleName()),
                        null,
                        ex);

        if (root.globalOptions.json() && !root.globalOptions.plain()) {
            writeJsonError(stdout, cliEx.errorCode(), cliEx.getMessage(), cliEx.remedy(), cliEx.candidates());
            return cliEx.exitCode();
        }

        boolean accessible = isAccessibleFallback(root.globalOptions, env, new String[0]);
        StreamStyle errStyle = resolveErrorStyle(root.globalOptions, env, new String[0]);
        String msg = normalizeMessage(cliEx.getMessage());

        if (accessible) {
            stderr.println("error: " + msg);
            if (cliEx.remedy() != null && !cliEx.remedy().isBlank()) {
                stderr.println("next: " + cliEx.remedy());
            }
        } else {
            stderr.println(errStyle.error("smartast4j:") + " " + msg);
            if (cliEx.remedy() != null && !cliEx.remedy().isBlank()) {
                stderr.println("Next: " + cliEx.remedy());
            }
        }

        if (isDebugActive(root.globalOptions, env)) {
            ex.printStackTrace(stderr);
        }
        return cliEx.exitCode();
    }

    private static void writeJsonError(
            PrintWriter stdout, String code, String message, String remedy, List<Map<String, Object>> candidates) {
        Map<String, Object> error = new LinkedHashMap<>();
        error.put("code", code);
        error.put("message", message);
        if (candidates != null && !candidates.isEmpty()) {
            error.put("candidates", candidates);
        }
        if (remedy != null && !remedy.isBlank()) {
            error.put("remedy", remedy);
        }
        Map<String, Object> envelope = new LinkedHashMap<>();
        envelope.put("tool", "smartast4j");
        envelope.put("schemaVersion", CliContext.JSON_SCHEMA_VERSION);
        envelope.put("error", error);
        stdout.println(Json.write(envelope));
    }

    private static String extractSuggestion(ParameterException ex) {
        if (ex instanceof UnmatchedArgumentException uae) {
            List<String> suggestions = uae.getSuggestions();
            if (suggestions != null && !suggestions.isEmpty()) {
                return "Did you mean: " + String.join(", ", suggestions) + "?";
            }
        }
        return null;
    }

    private static boolean isJsonRequested(GlobalOptions opts, String[] rawArgs) {
        boolean json = opts.json();
        boolean plain = opts.plain();
        for (String arg : rawArgs) {
            if ("--".equals(arg)) break;
            if ("--json".equals(arg)) json = true;
            else if ("--plain".equals(arg)) plain = true;
        }
        return json && !plain;
    }

    private static boolean isAccessibleFallback(GlobalOptions opts, TerminalEnv env, String[] rawArgs) {
        if (opts.accessibleFlag() != null) return opts.accessibleFlag();
        Boolean fromRaw = null;
        for (String arg : rawArgs) {
            if ("--".equals(arg)) break;
            if ("--accessible".equals(arg)) fromRaw = true;
            else if ("--no-accessible".equals(arg)) fromRaw = false;
        }
        if (fromRaw != null) return fromRaw;
        String envVal = env.env(ConfigKey.ACCESSIBLE.envVar());
        if (envVal != null && !envVal.isEmpty()) {
            try {
                return Boolean.parseBoolean(ConfigKey.ACCESSIBLE.normalize(envVal));
            } catch (IllegalArgumentException ignored) {
                return false;
            }
        }
        return env.isDumbTerminal();
    }

    private static StreamStyle resolveErrorStyle(GlobalOptions opts, TerminalEnv env, String[] rawArgs) {
        ColorMode mode = ColorMode.AUTO;
        String flagColor = opts.toFlagOverrides().get(ConfigKey.COLOR);
        if (flagColor != null) {
            mode = ColorMode.parse(flagColor);
        } else {
            for (String arg : rawArgs) {
                if ("--".equals(arg)) break;
                if ("--no-color".equals(arg)) mode = ColorMode.NEVER;
                else if (arg.startsWith("--color=")) {
                    try {
                        mode = ColorMode.parse(arg.substring("--color=".length()));
                    } catch (IllegalArgumentException ignored) {
                        mode = ColorMode.AUTO;
                    }
                }
            }
        }
        return TerminalCapabilities.resolveStreamStyle(env.stderrTty(), mode, env);
    }

    private static boolean isDebugActive(GlobalOptions opts, TerminalEnv env) {
        if (opts.debugFlag()) return true;
        String envVal = env.env(ConfigKey.DEBUG.envVar());
        if (envVal == null || envVal.isEmpty()) return false;
        try {
            return Boolean.parseBoolean(ConfigKey.DEBUG.normalize(envVal));
        } catch (IllegalArgumentException ignored) {
            return false;
        }
    }

    private static String normalizeMessage(String raw) {
        if (raw == null || raw.isBlank()) return "unexpected error";
        String trimmed = raw.trim();
        if (trimmed.endsWith(".")) {
            trimmed = trimmed.substring(0, trimmed.length() - 1);
        }
        return trimmed;
    }
}
