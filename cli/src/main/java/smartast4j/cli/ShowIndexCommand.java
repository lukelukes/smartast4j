package smartast4j.cli;

import picocli.CommandLine.Command;
import picocli.CommandLine.ParentCommand;
import smartast4j.core.Json;

import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;

/** {@code smartast4j show index} — reports index freshness, indexed modules, node/edge counts, and timestamps. */
@Command(
        name = "index",
        description = "Show index freshness, indexed modules, node/edge counts, and timestamps.",
        footer = {"", "Examples:", "  smartast4j show index", "  smartast4j show index --json"},
        mixinStandardHelpOptions = false)
public final class ShowIndexCommand implements Callable<Integer> {
    private static final DateTimeFormatter HUMAN_TIME =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss").withZone(ZoneId.systemDefault());

    @ParentCommand
    private ShowCommand parent;

    @Override
    public Integer call() {
        CliContext ctx = parent.context();
        EffectiveConfig cfg = ctx.config();
        TerminalCapabilities caps = ctx.capabilities();
        ctx.announceAccessibleIfNeeded();

        IndexStatus status = IndexScanner.scan(cfg.projectDir(), true);

        if (ctx.options().json()) {
            ctx.writeData(renderJson(status));
            return ExitCodes.OK;
        }
        if (ctx.options().plain()) {
            ctx.writeData(renderPlain(status));
            return ExitCodes.OK;
        }

        if (status.isMissing()) {
            if (!cfg.quiet()) {
                if (caps.accessible()) {
                    ctx.stderr().println("status: no index found");
                } else {
                    ctx.stderr().println("smartast4j: no index found");
                }
            }
            ctx.printNextHint("smartast4j build index");
            return ExitCodes.OK;
        }

        String output;
        if (caps.accessible()) {
            output = renderAccessible(status);
        } else if (!ctx.writingToFile() && caps.isNarrowTty(cfg.full())) {
            output = renderNarrow(status, ctx.dataStyle(), caps);
        } else {
            output = renderTable(status, ctx.dataStyle(), caps, ctx.shouldTruncateData());
        }

        ctx.writeData(output);

        int modCount = status.modules().size();
        String modWord = modCount == 1 ? "module" : "modules";
        if (status.isFresh()) {
            ctx.printStatusSuccess("Index is fresh (" + modCount + " " + modWord + ", " + status.totalDeclaredNodes()
                    + " declarations, " + status.totalEdges() + " edges)");
            ctx.printNextHint("smartast4j clean index --dry-run");
        } else {
            if (!cfg.quiet()) {
                String msg = "Index is stale (" + status.modifiedFilesCount() + " modified file"
                        + (status.modifiedFilesCount() == 1 ? "" : "s") + "; " + modCount + " " + modWord + ")";
                if (caps.accessible()) {
                    ctx.stderr().println("warning: " + msg);
                } else if (caps.stderrTty()) {
                    ctx.stderr()
                            .println(caps.stderrStyle().warning(caps.glyphs().warn()) + " " + msg);
                } else {
                    ctx.stderr().println("smartast4j: " + msg);
                }
            }
            ctx.printNextHint("smartast4j build index");
        }
        return ExitCodes.OK;
    }

    private static String renderJson(IndexStatus status) {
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
        envelope.put("command", "show index");
        envelope.put("project", status.projectDir().toString());
        envelope.put("freshness", status.freshness().label());
        envelope.put("modifiedFiles", status.modifiedFilesCount());
        if (status.oldestIndexTime() != null) {
            envelope.put("oldestIndexTime", status.oldestIndexTime().toString());
        }
        if (status.newestIndexTime() != null) {
            envelope.put("newestIndexTime", status.newestIndexTime().toString());
        }
        envelope.put("declaredNodes", status.totalDeclaredNodes());
        envelope.put("totalNodes", status.totalNodes());
        envelope.put("totalEdges", status.totalEdges());
        envelope.put("modules", mods);
        return Json.write(envelope) + "\n";
    }

    static String renderPlain(IndexStatus status) {
        StringBuilder sb = new StringBuilder();
        for (IndexStatus.ModuleIndex m : status.modules()) {
            sb.append(m.module())
                    .append('\t')
                    .append(m.declaredNodes())
                    .append('\t')
                    .append(m.totalNodes())
                    .append('\t')
                    .append(m.edgeCount())
                    .append('\t')
                    .append(m.lastModified())
                    .append('\t')
                    .append(m.relativeGraphFile())
                    .append('\n');
        }
        return sb.toString();
    }

    static String renderAccessible(IndexStatus status) {
        StringBuilder sb = new StringBuilder();
        for (IndexStatus.ModuleIndex m : status.modules()) {
            sb.append("result: module=")
                    .append(m.module())
                    .append(" declarations=")
                    .append(m.declaredNodes())
                    .append(" nodes=")
                    .append(m.totalNodes())
                    .append(" edges=")
                    .append(m.edgeCount())
                    .append(" updated=")
                    .append(HUMAN_TIME.format(m.lastModified()))
                    .append(" path=")
                    .append(m.relativeGraphFile())
                    .append('\n');
        }
        return sb.toString();
    }

    static String renderNarrow(IndexStatus status, StreamStyle style, TerminalCapabilities caps) {
        StringBuilder sb = new StringBuilder();
        int maxPath = Math.max(12, caps.columns() - 4);
        for (IndexStatus.ModuleIndex m : status.modules()) {
            String path = DisplayWidth.truncateMiddle(
                    m.relativeGraphFile().toString(), maxPath, caps.glyphs().ellipsis());
            sb.append("  ")
                    .append(style.symbol(m.module()))
                    .append(" (")
                    .append(m.declaredNodes())
                    .append(" decls, ")
                    .append(m.edgeCount())
                    .append(" edges)\n")
                    .append("    ")
                    .append(style.muted(path))
                    .append('\n');
        }
        return sb.toString();
    }

    static String renderTable(IndexStatus status, StreamStyle style, TerminalCapabilities caps, boolean truncate) {
        int modW = "MODULE".length();
        int declW = "DECLS".length();
        int edgeW = "EDGES".length();
        int timeW = "UPDATED".length();
        for (IndexStatus.ModuleIndex m : status.modules()) {
            modW = Math.max(modW, DisplayWidth.columns(m.module()));
            declW = Math.max(declW, Integer.toString(m.declaredNodes()).length());
            edgeW = Math.max(edgeW, Integer.toString(m.edgeCount()).length());
            timeW = Math.max(timeW, HUMAN_TIME.format(m.lastModified()).length());
        }
        int pathBudget = Math.max(12, caps.columns() - (2 + modW + 2 + declW + 2 + edgeW + 2 + timeW + 2));

        StringBuilder sb = new StringBuilder();
        sb.append("  ")
                .append(style.columnHeader(DisplayWidth.padRight("MODULE", modW)))
                .append("  ")
                .append(style.columnHeader(DisplayWidth.padRight("DECLS", declW)))
                .append("  ")
                .append(style.columnHeader(DisplayWidth.padRight("EDGES", edgeW)))
                .append("  ")
                .append(style.columnHeader(DisplayWidth.padRight("UPDATED", timeW)))
                .append("  ")
                .append(style.columnHeader("PATH"))
                .append('\n');

        for (IndexStatus.ModuleIndex m : status.modules()) {
            String path = m.relativeGraphFile().toString();
            if (truncate) {
                path = DisplayWidth.truncateMiddle(
                        path, pathBudget, caps.glyphs().ellipsis());
            }
            sb.append("  ")
                    .append(style.symbol(DisplayWidth.padRight(m.module(), modW)))
                    .append("  ")
                    .append(DisplayWidth.padRight(Integer.toString(m.declaredNodes()), declW))
                    .append("  ")
                    .append(DisplayWidth.padRight(Integer.toString(m.edgeCount()), edgeW))
                    .append("  ")
                    .append(style.muted(DisplayWidth.padRight(HUMAN_TIME.format(m.lastModified()), timeW)))
                    .append("  ")
                    .append(style.muted(path))
                    .append('\n');
        }
        return sb.toString();
    }
}
