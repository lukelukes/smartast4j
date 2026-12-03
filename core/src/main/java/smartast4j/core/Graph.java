package smartast4j.core;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Immutable semantic graph of Java declarations and their relationships.
 */
public final class Graph {
    private final Map<String, Node> nodes;
    private final List<Edge> edges;
    private final Map<String, List<Edge>> outgoing;
    private final Map<String, List<Edge>> incoming;

    private Graph(Map<String, Node> nodes, List<Edge> edges) {
        this.nodes = Collections.unmodifiableMap(new LinkedHashMap<>(nodes));
        this.edges = List.copyOf(edges);
        Map<String, List<Edge>> out = new HashMap<>();
        Map<String, List<Edge>> in = new HashMap<>();
        for (Edge e : this.edges) {
            if (e.fromId() != null) {
                out.computeIfAbsent(e.fromId(), k -> new ArrayList<>()).add(e);
            }
            if (e.toId() != null) {
                in.computeIfAbsent(e.toId(), k -> new ArrayList<>()).add(e);
            }
        }
        this.outgoing = freezeLists(out);
        this.incoming = freezeLists(in);
    }

    private static Map<String, List<Edge>> freezeLists(Map<String, List<Edge>> map) {
        Map<String, List<Edge>> frozen = new HashMap<>(map.size());
        map.forEach((k, v) -> frozen.put(k, List.copyOf(v)));
        return Collections.unmodifiableMap(frozen);
    }

    public static Builder builder() {
        return new Builder();
    }

    public Collection<Node> nodes() {
        return nodes.values();
    }

    public Map<String, Node> nodeMap() {
        return nodes;
    }

    public Node node(String id) {
        return id == null ? null : nodes.get(id);
    }

    public boolean containsNode(String id) {
        return id != null && nodes.containsKey(id);
    }

    public List<Edge> edges() {
        return edges;
    }

    public List<Edge> outgoing(String fromId) {
        return fromId == null ? List.of() : outgoing.getOrDefault(fromId, List.of());
    }

    public List<Edge> incoming(String toId) {
        return toId == null ? List.of() : incoming.getOrDefault(toId, List.of());
    }

    public static final class Builder {
        private record EdgeKey(String fromId, String toId, EdgeKind kind) {}

        private final Map<String, Node> nodes = new LinkedHashMap<>();
        private final Set<Edge> edges = new LinkedHashSet<>();
        private final Map<EdgeKey, Edge> unlocatedEdges = new HashMap<>();
        private final Set<EdgeKey> locatedKeys = new HashSet<>();

        public Builder addNode(Node node) {
            Node existing = nodes.get(node.id());
            // Prefer declared over external stub, and main over non-main if both are declared.
            if (existing == null
                    || (existing.external() && !node.external())
                    || (!existing.external() && !node.external() && !existing.isMain() && node.isMain())) {
                nodes.put(node.id(), node);
            }
            return this;
        }

        public Builder addEdge(Edge edge) {
            EdgeKey key = new EdgeKey(edge.fromId(), edge.toId(), edge.kind());
            if (edge.isUnlocated()) {
                if (locatedKeys.contains(key)) {
                    return this;
                }
                unlocatedEdges.putIfAbsent(key, edge);
                edges.add(edge);
            } else {
                locatedKeys.add(key);
                Edge prev = unlocatedEdges.remove(key);
                if (prev != null) {
                    edges.remove(prev);
                }
                edges.add(edge);
            }
            return this;
        }

        public Graph build() {
            return new Graph(nodes, new ArrayList<>(edges));
        }
    }
}
