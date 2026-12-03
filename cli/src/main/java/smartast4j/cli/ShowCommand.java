package smartast4j.cli;

import picocli.CommandLine.Command;
import picocli.CommandLine.Model.CommandSpec;
import picocli.CommandLine.ParentCommand;
import picocli.CommandLine.Spec;

import java.util.concurrent.Callable;

/** {@code smartast4j show <noun>} verb group for single-item detail and status views. */
@Command(
        name = "show",
        description = "Inspect configuration, index status, or symbol details.",
        subcommands = {ShowConfigCommand.class, ShowIndexCommand.class},
        footer = {
            "",
            "Examples:",
            "  smartast4j show index",
            "  smartast4j show config",
            "  smartast4j show config --json"
        },
        mixinStandardHelpOptions = false)
public final class ShowCommand implements Callable<Integer> {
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
