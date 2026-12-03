package smartast4j.cli;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

/**
 * Coordinates fast mtime freshness checks with on-demand Gradle auto-indexing for both {@code build index} and query
 * commands.
 */
public final class IndexService {
    private static final DateTimeFormatter SHORT_TIME =
            DateTimeFormatter.ofPattern("HH:mm").withZone(ZoneId.systemDefault());

    public record EnsureResult(IndexStatus status, boolean refreshed, long durationMillis) {}

    private IndexService() {}

    /**
     * Ensures a usable index exists for {@code ctx.config().projectDir()}, invoking Gradle only when needed (or when
     * {@code force} is true) and emitting concise status/stale warnings on stderr.
     */
    public static EnsureResult ensureIndex(CliContext ctx, boolean force) {
        EffectiveConfig cfg = ctx.config();
        IndexStatus pre = IndexScanner.scan(cfg.projectDir(), false);

        boolean needsRefresh = force || !pre.isFresh();
        if (needsRefresh && (force || cfg.refresh())) {
            GradleInvoker.Result run = GradleInvoker.run(ctx, force);
            IndexStatus post = IndexScanner.scan(cfg.projectDir(), true);
            if (post.isMissing()) {
                throw CliException.runtime(
                        "Gradle completed but wrote no build/smartast4j/graph.jsonl files",
                        "check that the project applies the Java plugin and has Java sources",
                        null);
            }
            emitIndexedStatus(ctx, post.modules().size(), run.durationMillis());
            return new EnsureResult(post, true, run.durationMillis());
        }

        if (pre.isMissing()) {
            throw CliException.runtime(
                    "no index found in " + cfg.projectDir()
                            + "; run without --no-refresh or run 'smartast4j build index'",
                    "smartast4j build index",
                    null);
        }

        if (pre.isStale()) {
            emitStaleWarning(ctx, pre);
        }
        return new EnsureResult(IndexScanner.scan(cfg.projectDir(), true), false, 0L);
    }

    static String formatSeconds(long millis) {
        return String.format(Locale.ROOT, "%.1fs", millis / 1000.0);
    }

    private static void emitIndexedStatus(CliContext ctx, int modules, long durationMillis) {
        String noun = modules == 1 ? "module" : "modules";
        String elapsed = formatSeconds(durationMillis);
        ctx.printStatusSuccess("Indexed " + modules + " " + noun + " in " + elapsed);
    }

    private static void emitStaleWarning(CliContext ctx, IndexStatus status) {
        if (ctx.config().quiet() || ctx.options().json() || ctx.options().plain()) return;
        TerminalCapabilities caps = ctx.capabilities();
        Instant ts = status.oldestIndexTime();
        String since = ts != null ? SHORT_TIME.format(ts) : "last build";
        int count = status.modifiedFilesCount();
        String msg = "index is stale (" + count + " file" + (count == 1 ? "" : "s") + " modified since " + since
                + "); run without --no-refresh to update";
        if (caps.accessible()) {
            ctx.stderr().println("warning: " + msg);
        } else if (caps.stderrTty()) {
            ctx.stderr().println(caps.stderrStyle().warning(caps.glyphs().warn()) + " " + msg);
        } else {
            ctx.stderr().println("smartast4j: " + msg);
        }
        ctx.stderr().flush();
    }
}
