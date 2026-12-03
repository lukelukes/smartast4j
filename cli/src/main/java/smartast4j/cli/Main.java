package smartast4j.cli;

import java.io.OutputStreamWriter;
import java.io.PrintWriter;
import java.nio.charset.StandardCharsets;

/** Executable entry point for the {@code smartast4j} CLI. */
public final class Main {
    private Main() {}

    public static void main(String[] args) {
        TerminalEnv env = TerminalEnv.detect();
        PrintWriter out = new PrintWriter(new OutputStreamWriter(System.out, StandardCharsets.UTF_8), false);
        PrintWriter err = new PrintWriter(new OutputStreamWriter(System.err, StandardCharsets.UTF_8), false);
        int exitCode = SmartAst4jCli.run(args, env, out, err);
        out.flush();
        err.flush();
        System.exit(exitCode);
    }
}
