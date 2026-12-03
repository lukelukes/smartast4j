package smartast4j.cli;

import picocli.CommandLine.Command;
import picocli.CommandLine.ParentCommand;
import smartast4j.core.Json;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;

/** {@code smartast4j show config} — displays effective settings and their origins. */
@Command(
        name = "config",
        description = "Show effective settings and where each value came from.",
        footer = {
            "",
            "Examples:",
            "  smartast4j show config",
            "  smartast4j show config --json",
            "  smartast4j show config -c refresh=false"
        },
        mixinStandardHelpOptions = false)
public final class ShowConfigCommand implements Callable<Integer> {
    @ParentCommand
    private ShowCommand parent;

    @Override
    public Integer call() {
        CliContext ctx = parent.context();
        EffectiveConfig cfg = ctx.config();
        TerminalCapabilities caps = ctx.capabilities();
        ctx.announceAccessibleIfNeeded();

        List<ConfigValue> settings = new ArrayList<>(cfg.all());
        String output;
        if (ctx.options().json()) {
            output = renderJson(cfg, settings);
        } else if (ctx.options().plain()) {
            output = renderPlain(settings);
        } else if (caps.accessible()) {
            output = renderAccessible(settings);
        } else if (!ctx.writingToFile() && caps.isNarrowTty(cfg.full())) {
            output = renderNarrow(settings, ctx.dataStyle(), caps);
        } else {
            output = renderTable(settings, ctx.dataStyle(), caps, ctx.shouldTruncateData());
        }

        ctx.writeData(output);
        ctx.printStatusSuccess(settings.size() + " settings loaded");
        ctx.printNextHint("smartast4j show config --json");
        return ExitCodes.OK;
    }

    private static String renderJson(EffectiveConfig cfg, List<ConfigValue> settings) {
        List<Map<String, Object>> rows = new ArrayList<>();
        for (ConfigValue cv : settings) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("key", cv.key().key());
            row.put("value", cv.value());
            row.put("origin", cv.origin().label());
            if (cv.source() != null) {
                row.put("source", cv.source());
            }
            rows.add(row);
        }
        Map<String, Object> envelope = new LinkedHashMap<>();
        envelope.put("tool", "smartast4j");
        envelope.put("schemaVersion", CliContext.JSON_SCHEMA_VERSION);
        envelope.put("command", "show config");
        envelope.put("project", cfg.projectDir().toString());
        envelope.put("settings", rows);
        return Json.write(envelope) + "\n";
    }

    private static String renderPlain(List<ConfigValue> settings) {
        StringBuilder sb = new StringBuilder();
        for (ConfigValue cv : settings) {
            sb.append(cv.key().key())
                    .append('\t')
                    .append(cv.value())
                    .append('\t')
                    .append(cv.originDisplay())
                    .append('\n');
        }
        return sb.toString();
    }

    private static String renderAccessible(List<ConfigValue> settings) {
        StringBuilder sb = new StringBuilder();
        for (ConfigValue cv : settings) {
            sb.append("result: ")
                    .append(cv.key().key())
                    .append('=')
                    .append(cv.value())
                    .append(" (origin: ")
                    .append(cv.originDisplay())
                    .append(")\n");
        }
        return sb.toString();
    }

    private static String renderNarrow(List<ConfigValue> settings, StreamStyle style, TerminalCapabilities caps) {
        StringBuilder sb = new StringBuilder();
        int maxOrigin = Math.max(10, caps.columns() - 12);
        for (ConfigValue cv : settings) {
            String origin = DisplayWidth.truncateMiddle(
                    cv.originDisplay(), maxOrigin, caps.glyphs().ellipsis());
            sb.append("  ")
                    .append(style.symbol(cv.key().key()))
                    .append(" = ")
                    .append(cv.value())
                    .append('\n')
                    .append("    ")
                    .append(style.muted("origin: " + origin))
                    .append('\n');
        }
        return sb.toString();
    }

    private static String renderTable(
            List<ConfigValue> settings, StreamStyle style, TerminalCapabilities caps, boolean truncate) {
        int keyWidth = "KEY".length();
        int valWidth = "VALUE".length();
        for (ConfigValue cv : settings) {
            keyWidth = Math.max(keyWidth, DisplayWidth.columns(cv.key().key()));
            valWidth = Math.max(valWidth, DisplayWidth.columns(cv.value()));
        }

        int originBudget = Math.max(12, caps.columns() - (2 + keyWidth + 2 + valWidth + 2));
        StringBuilder sb = new StringBuilder();
        sb.append("  ")
                .append(style.columnHeader(DisplayWidth.padRight("KEY", keyWidth)))
                .append("  ")
                .append(style.columnHeader(DisplayWidth.padRight("VALUE", valWidth)))
                .append("  ")
                .append(style.columnHeader("ORIGIN"))
                .append('\n');

        for (ConfigValue cv : settings) {
            String originText = cv.originDisplay();
            if (truncate) {
                originText = DisplayWidth.truncateMiddle(
                        originText, originBudget, caps.glyphs().ellipsis());
            }
            String paddedKey = DisplayWidth.padRight(cv.key().key(), keyWidth);
            String paddedVal = DisplayWidth.padRight(cv.value(), valWidth);
            sb.append("  ")
                    .append(style.symbol(paddedKey))
                    .append("  ")
                    .append(paddedVal)
                    .append("  ")
                    .append(style.muted(originText))
                    .append('\n');
        }
        return sb.toString();
    }
}
