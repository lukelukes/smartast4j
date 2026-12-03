package smartast4j.cli;

import picocli.CommandLine.Command;
import picocli.CommandLine.Option;
import picocli.CommandLine.ParentCommand;
import smartast4j.core.Json;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;

/** {@code smartast4j build index [--force]} — builds or refreshes cached {@code graph.jsonl} files via Gradle. */
@Command(
        name = "index",
        description = "Build or refresh the semantic graph index via Gradle.",
        footer = {
            "",
            "Examples:",
            "  smartast4j build index",
            "  smartast4j build index --force",
            "  smartast4j build index --json"
        },
        mixinStandardHelpOptions = false)
public final class BuildIndexCommand implements Callable<Integer> {
    @ParentCommand
    private BuildCommand parent;

    @Option(
            names = {"-f", "--force"},
            description = "Ignore mtime freshness check and re-run smartast4jIndex.")
    private boolean force;

    @Override
    public Integer call() {
        CliContext ctx = parent.context();
        EffectiveConfig cfg = ctx.config();
        TerminalCapabilities caps = ctx.capabilities();
        ctx.announceAccessibleIfNeeded();

        IndexService.EnsureResult result = IndexService.ensureIndex(ctx, force);
        IndexStatus status = result.status();

        String output;
        if (ctx.options().json()) {
            output = renderJson(result);
        } else if (ctx.options().plain()) {
            output = ShowIndexCommand.renderPlain(status);
        } else if (caps.accessible()) {
            output = ShowIndexCommand.renderAccessible(status);
        } else if (!ctx.writingToFile() && caps.isNarrowTty(cfg.full())) {
            output = ShowIndexCommand.renderNarrow(status, ctx.dataStyle(), caps);
        } else {
            output = ShowIndexCommand.renderTable(status, ctx.dataStyle(), caps, ctx.shouldTruncateData());
        }

        ctx.writeData(output);
        if (!result.refreshed()) {
            int count = status.modules().size();
            ctx.printStatusSuccess("Index is up to date (" + count + " module" + (count == 1 ? "" : "s") + ")");
            ctx.printNextHint("smartast4j show index");
        } else {
            ctx.printNextHint("smartast4j show index");
        }
        return ExitCodes.OK;
    }

    private static String renderJson(IndexService.EnsureResult result) {
        IndexStatus status = result.status();
        List<Map<String, Object>> mods = new ArrayList<>();
        for (IndexStatus.ModuleIndex m : status.modules()) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("module", m.module());
            row.put("path", m.relativeGraphFile().toString());
            row.put("declaredNodes", m.declaredNodes());
            row.put("totalNodes", m.totalNodes());
            row.put("edges", m.edgeCount());
            row.put("lastModified", m.lastModified().toString());
            mods.add(row);
        }
        Map<String, Object> envelope = new LinkedHashMap<>();
        envelope.put("tool", "smartast4j");
        envelope.put("schemaVersion", CliContext.JSON_SCHEMA_VERSION);
        envelope.put("command", "build index");
        envelope.put("project", status.projectDir().toString());
        envelope.put("refreshed", result.refreshed());
        envelope.put("durationMs", result.durationMillis());
        envelope.put("freshness", status.freshness().label());
        envelope.put("declaredNodes", status.totalDeclaredNodes());
        envelope.put("totalNodes", status.totalNodes());
        envelope.put("totalEdges", status.totalEdges());
        envelope.put("modules", mods);
        return Json.write(envelope) + "\n";
    }
}
