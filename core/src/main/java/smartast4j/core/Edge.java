package smartast4j.core;

import java.nio.file.Path;

/**
 * A directed relation between two symbols in the semantic graph.
 *
 * @param fromId    origin symbol id (may be {@code null} for unattributed references)
 * @param toId      target symbol id
 * @param kind      relation kind
 * @param file      call/reference site file, or {@code null} for unlocated structural edges
 * @param line      1-based line number, or {@code 0} when unavailable
 * @param column    1-based column number, or {@code 0} when unavailable
 * @param sourceSet source set containing the edge (e.g. {@code "main"}, {@code "test"}), or {@code null} for
 *                  unlocated structural edges
 */
public record Edge(String fromId, String toId, EdgeKind kind, Path file, int line, int column, String sourceSet) {

    public Edge(String fromId, String toId, EdgeKind kind, String sourceSet) {
        this(fromId, toId, kind, null, 0, 0, sourceSet);
    }

    /** True if this edge carries no source location or source-set attribution (e.g. expanded external hierarchy). */
    public boolean isUnlocated() {
        return file == null && line == 0 && column == 0 && sourceSet == null;
    }
}
