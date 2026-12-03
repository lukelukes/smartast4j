package smartast4j.cli;

import picocli.CommandLine.Command;
import picocli.CommandLine.Model.CommandSpec;
import picocli.CommandLine.ParentCommand;
import picocli.CommandLine.Spec;

import java.util.concurrent.Callable;

/** {@code smartast4j clean <noun>} verb group. */
@Command(
        name = "clean",
        description = "Remove cached smartast4j artifacts.",
        subcommands = {CleanIndexCommand.class},
        footer = {"", "Examples:", "  smartast4j clean index --dry-run", "  smartast4j clean index"},
        mixinStandardHelpOptions = false)
public final class CleanCommand implements Callable<Integer> {
    @ParentCommand
    private SmartAst4jCli root;

    @Spec
    private CommandSpec spec;

    public CliContext context() {
        return root.context();
    }

    @Override
    public Integer call() {
        spec.commandLine().usage(root.stderr());
        return ExitCodes.USAGE_ERROR;
    }
}
