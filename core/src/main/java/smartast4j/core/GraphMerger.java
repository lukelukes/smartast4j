package smartast4j.core;

import java.util.Collection;
import java.util.List;
import java.util.Map;

/**
 * Merges multiple module {@link Graph}s into a single cross-module semantic graph.
 *
 * <p>Merge rules:
 * <ul>
 *   <li>Declared nodes ({@code external == false}) replace external stubs ({@code external == true}) with the same id.
 *   <li>Duplicate identical edges are deduplicated while distinct call-site locations are preserved.
 *   <li>Unlocated structural edges (e.g. external supertype or meta-annotation expansions) are subsumed when a module
 *       provides a located edge for the same {@code (fromId, toId, kind)}.
 * </ul>
 */
public final class GraphMerger {
    private GraphMerger() {}

    public static Graph merge(Graph... graphs) {
        return merge(List.of(graphs));
    }

    public static Graph merge(Collection<Graph> graphs) {
        Graph.Builder builder = Graph.builder();
        for (Graph graph : graphs) {
            if (graph == null) continue;
            for (Node node : graph.nodes()) {
                builder.addNode(node);
            }
            for (Edge edge : graph.edges()) {
                builder.addEdge(edge);
            }
        }
        return builder.build();
    }

    /**
     * Merges module graphs keyed by module name (e.g. {@code ":core"}, {@code ":api"}), stamping {@code module} onto
     * non-external nodes that do not already carry a module name.
     */
    public static Graph merge(Map<String, Graph> graphsByModule) {
        Graph.Builder builder = Graph.builder();
        for (Map.Entry<String, Graph> entry : graphsByModule.entrySet()) {
            String module = entry.getKey();
            Graph graph = entry.getValue();
            if (graph == null) continue;
            for (Node node : graph.nodes()) {
                Node tagged =
                        (!node.external() && node.module() == null && module != null) ? node.withModule(module) : node;
                builder.addNode(tagged);
            }
            for (Edge edge : graph.edges()) {
                builder.addEdge(edge);
            }
        }
        return builder.build();
    }
}
