package smartast4j.cli;

import java.nio.file.Path;
import java.time.Instant;
import java.util.List;

/** Snapshot of cached {@code build/smartast4j/graph.jsonl} files and mtime freshness for a project. */
public record IndexStatus(
        Path projectDir,
        Freshness freshness,
        List<ModuleIndex> modules,
        Instant oldestIndexTime,
        Instant newestIndexTime,
        int modifiedFilesCount,
        List<Path> modifiedSample) {

    public enum Freshness {
        FRESH("fresh"),
        STALE("stale"),
        MISSING("missing");

        private final String label;

        Freshness(String label) {
            this.label = label;
        }

        public String label() {
            return label;
        }
    }

    public record ModuleIndex(
            String module,
            Path graphFile,
            Path relativeGraphFile,
            int totalNodes,
            int declaredNodes,
            int edgeCount,
            Instant lastModified) {}

    public boolean isFresh() {
        return freshness == Freshness.FRESH;
    }

    public boolean isStale() {
        return freshness == Freshness.STALE;
    }

    public boolean isMissing() {
        return freshness == Freshness.MISSING;
    }

    public int totalNodes() {
        return modules.stream().mapToInt(ModuleIndex::totalNodes).sum();
    }

    public int totalDeclaredNodes() {
        return modules.stream().mapToInt(ModuleIndex::declaredNodes).sum();
    }

    public int totalEdges() {
        return modules.stream().mapToInt(ModuleIndex::edgeCount).sum();
    }
}
