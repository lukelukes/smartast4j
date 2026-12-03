package smartast4j.cli;

import picocli.CommandLine.Command;
import picocli.CommandLine.Option;
import picocli.CommandLine.ParentCommand;
import smartast4j.core.Json;

import java.io.IOException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;

/** {@code smartast4j clean index [-n|--dry-run] [-y|--yes]} — removes cached {@code smartast4j} index files. */
@Command(
        name = "index",
        description = "Remove cached smartast4j index files.",
        footer = {
            "",
            "Examples:",
            "  smartast4j clean index --dry-run",
            "  smartast4j clean index",
            "  smartast4j clean index --json"
        },
        mixinStandardHelpOptions = false)
public final class CleanIndexCommand implements Callable<Integer> {
    @ParentCommand
    private CleanCommand parent;

    @Option(
            names = {"-n", "--dry-run"},
            description = "Print cached index paths that would be deleted without removing them.")
    private boolean dryRun;

    @Option(
            names = {"-y", "--yes"},
            description = "Skip any confirmation prompts.")
    private boolean yes;

    @Override
    public Integer call() {
        CliContext ctx = parent.context();
        EffectiveConfig cfg = ctx.config();
        TerminalCapabilities caps = ctx.capabilities();
        ctx.announceAccessibleIfNeeded();

        Path projectDir = cfg.projectDir();
        List<Path> targets = IndexScanner.findCleanTargets(projectDir);
        List<String> relativePaths =
                targets.stream().map(p -> projectDir.relativize(p).toString()).toList();

        if (!dryRun) {
            for (Path target : targets) {
                deleteRecursively(target);
                pruneIfEmptyDir(target.getParent());
            }
        }

        if (ctx.options().json()) {
            ctx.writeData(renderJson(projectDir, dryRun, relativePaths));
            return ExitCodes.OK;
        }
        if (ctx.options().plain()) {
            StringBuilder sb = new StringBuilder();
            for (String rel : relativePaths) {
                sb.append(rel).append('\n');
            }
            ctx.writeData(sb.toString());
            return ExitCodes.OK;
        }

        if (relativePaths.isEmpty()) {
            if (!cfg.quiet()) {
                if (caps.accessible()) {
                    ctx.stderr().println("status: no cached index files found");
                } else {
                    ctx.stderr().println("smartast4j: no cached index files found");
                }
            }
            ctx.printNextHint("smartast4j build index");
            return ExitCodes.OK;
        }

        StringBuilder out = new StringBuilder();
        StreamStyle style = ctx.dataStyle();
        for (String rel : relativePaths) {
            if (caps.accessible()) {
                out.append("result: ")
                        .append(dryRun ? "would-remove " : "removed ")
                        .append(rel)
                        .append('\n');
            } else {
                out.append("  ").append(style.muted(rel)).append('\n');
            }
        }
        ctx.writeData(out.toString());

        int count = relativePaths.size();
        String itemWord = count == 1 ? "path" : "paths";
        if (dryRun) {
            ctx.printStatusSuccess("Would remove " + count + " cached index " + itemWord + " (dry run)");
            ctx.printNextHint("smartast4j clean index");
        } else {
            ctx.printStatusSuccess("Removed " + count + " cached index " + itemWord);
            ctx.printNextHint("smartast4j build index");
        }
        return ExitCodes.OK;
    }

    private static String renderJson(Path projectDir, boolean dryRun, List<String> paths) {
        Map<String, Object> envelope = new LinkedHashMap<>();
        envelope.put("tool", "smartast4j");
        envelope.put("schemaVersion", CliContext.JSON_SCHEMA_VERSION);
        envelope.put("command", "clean index");
        envelope.put("project", projectDir.toString());
        envelope.put("dryRun", dryRun);
        envelope.put("paths", new ArrayList<>(paths));
        return Json.write(envelope) + "\n";
    }

    private static void deleteRecursively(Path target) {
        if (!Files.exists(target)) return;
        try {
            if (Files.isDirectory(target)) {
                Files.walkFileTree(target, new SimpleFileVisitor<>() {
                    @Override
                    public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) throws IOException {
                        Files.deleteIfExists(file);
                        return FileVisitResult.CONTINUE;
                    }

                    @Override
                    public FileVisitResult postVisitDirectory(Path dir, IOException exc) throws IOException {
                        if (exc != null) throw exc;
                        Files.deleteIfExists(dir);
                        return FileVisitResult.CONTINUE;
                    }
                });
            } else {
                Files.deleteIfExists(target);
            }
        } catch (IOException e) {
            throw CliException.runtime("failed to delete " + target + ": " + e.getMessage(), null, e);
        }
    }

    private static void pruneIfEmptyDir(Path dir) {
        if (dir == null || !Files.isDirectory(dir)) return;
        try (var stream = Files.list(dir)) {
            if (stream.findAny().isEmpty()) {
                Files.deleteIfExists(dir);
            }
        } catch (IOException ignored) {
            // Non-fatal cleanup
        }
    }
}
