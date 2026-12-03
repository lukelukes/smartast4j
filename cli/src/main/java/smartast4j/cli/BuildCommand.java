package smartast4j.cli;

import picocli.CommandLine.Command;
import picocli.CommandLine.Model.CommandSpec;
import picocli.CommandLine.ParentCommand;
import picocli.CommandLine.Spec;

import java.util.concurrent.Callable;

/** {@code smartast4j build <noun>} verb group. */
@Command(
        name = "build",
        description = "Build or refresh cached project artifacts.",
        subcommands = {BuildIndexCommand.class},
        footer = {"", "Examples:", "  smartast4j build index", "  smartast4j build index --force"},
        mixinStandardHelpOptions = false)
public final class BuildCommand implements Callable<Integer> {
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
