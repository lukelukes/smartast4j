package smartast4j.core;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.Reader;
import java.io.StringReader;
import java.io.StringWriter;
import java.io.UncheckedIOException;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Lossless, deterministic JSON Lines ({@code graph.jsonl}) codec for {@link Graph}.
 *
 * <p>Format:
 * <ol>
 *   <li>Header line: {@code {"type":"header","schemaVersion":1}}
 *   <li>Zero or more node lines sorted by {@link Node#id}: {@code {"type":"node",...}}
 *   <li>Zero or more edge lines in deterministic order: {@code {"type":"edge",...}}
 * </ol>
 */
public final class JsonlCodec {
    public static final int SCHEMA_VERSION = 1;

    private static final Comparator<Edge> EDGE_ORDER = Comparator.comparing(
                    (Edge e) -> e.fromId() == null ? "" : e.fromId())
            .thenComparing(e -> e.toId() == null ? "" : e.toId())
            .thenComparing(e -> e.kind().label())
            .thenComparing(e -> e.file() == null ? "" : e.file().toString())
            .thenComparingInt(Edge::line)
            .thenComparingInt(Edge::column)
            .thenComparing(e -> e.sourceSet() == null ? "" : e.sourceSet());

    private JsonlCodec() {}

    public static void write(Graph graph, Path file) {
        try {
            Path parent = file.toAbsolutePath().getParent();
            if (parent != null) Files.createDirectories(parent);
            try (Writer writer = Files.newBufferedWriter(file, StandardCharsets.UTF_8)) {
                write(graph, writer);
            }
        } catch (IOException e) {
            throw new UncheckedIOException("Failed to write graph to " + file, e);
        }
    }

    public static void write(Graph graph, Writer writer) throws IOException {
        StringBuilder line = new StringBuilder(256);

        // Header line
        Map<String, Object> header = new LinkedHashMap<>();
        header.put("type", "header");
        header.put("schemaVersion", SCHEMA_VERSION);
        writeLine(header, line, writer);

        // Nodes sorted by id for deterministic output
        List<Node> nodes = new ArrayList<>(graph.nodes());
        nodes.sort(Comparator.comparing(Node::id));
        for (Node n : nodes) {
            writeLine(encodeNode(n), line, writer);
        }

        // Edges in deterministic order
        List<Edge> edges = new ArrayList<>(graph.edges());
        edges.sort(EDGE_ORDER);
        for (Edge e : edges) {
            writeLine(encodeEdge(e), line, writer);
        }
    }

    public static String toJsonl(Graph graph) {
        StringWriter sw = new StringWriter();
        try {
            write(graph, sw);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return sw.toString();
    }

    public static Graph read(Path file) {
        try (Reader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            return read(reader);
        } catch (IOException e) {
            throw new UncheckedIOException("Failed to read graph from " + file, e);
        }
    }

    public static Graph read(Reader reader) throws IOException {
        BufferedReader br = reader instanceof BufferedReader b ? b : new BufferedReader(reader);
        Graph.Builder builder = Graph.builder();
        String raw;
        int lineNum = 0;
        while ((raw = br.readLine()) != null) {
            lineNum++;
            if (raw.isBlank()) continue;
            Map<String, Object> obj;
            try {
                obj = Json.parseObject(raw);
            } catch (IllegalArgumentException e) {
                throw new IllegalArgumentException("Malformed JSONL at line " + lineNum + ": " + e.getMessage(), e);
            }
            String type = requireString(obj, "type", lineNum);
            switch (type) {
                case "header" -> {
                    int version = requireInt(obj, "schemaVersion", lineNum);
                    if (version != SCHEMA_VERSION) {
                        throw new IllegalArgumentException("Unsupported graph.jsonl schemaVersion " + version
                                + " at line " + lineNum + " (supported: " + SCHEMA_VERSION + ")");
                    }
                }
                case "node" -> builder.addNode(decodeNode(obj, lineNum));
                case "edge" -> builder.addEdge(decodeEdge(obj, lineNum));
                default ->
                    throw new IllegalArgumentException(
                            "Unknown graph.jsonl record type '" + type + "' at line " + lineNum);
            }
        }
        return builder.build();
    }

    public static Graph fromJsonl(String jsonl) {
        try {
            return read(new StringReader(jsonl));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static void writeLine(Map<String, Object> obj, StringBuilder buf, Writer writer) throws IOException {
        buf.setLength(0);
        Json.writeCompact(obj, buf);
        buf.append('\n');
        writer.write(buf.toString());
    }

    private static Map<String, Object> encodeNode(Node n) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("type", "node");
        m.put("id", n.id());
        if (n.binaryName() != null) m.put("binaryName", n.binaryName());
        m.put("kind", n.kind().label());
        m.put("name", n.name());
        m.put("simpleName", n.simpleName());
        if (n.ownerId() != null) m.put("ownerId", n.ownerId());
        if (!n.modifiers().isEmpty()) {
            List<String> mods = new ArrayList<>(n.modifiers());
            mods.sort(Comparator.naturalOrder());
            m.put("modifiers", mods);
        }
        if (n.returnType() != null) m.put("returnType", n.returnType());
        if (!n.paramTypes().isEmpty()) m.put("paramTypes", n.paramTypes());
        if (!n.recordComponents().isEmpty()) m.put("recordComponents", n.recordComponents());
        if (n.file() != null) m.put("file", n.file().toString());
        if (n.position() != 0) m.put("position", n.position());
        if (n.line() != 0) m.put("line", n.line());
        if (n.column() != 0) m.put("column", n.column());
        if (n.sourceSet() != null) m.put("sourceSet", n.sourceSet());
        if (n.module() != null) m.put("module", n.module());
        if (n.external()) m.put("external", true);
        if (n.explicit()) m.put("explicit", true);
        if (n.suppressed()) m.put("suppressed", true);
        if (n.generated()) m.put("generated", true);
        return m;
    }

    private static Node decodeNode(Map<String, Object> m, int lineNum) {
        String id = requireString(m, "id", lineNum);
        String binaryName = optionalString(m, "binaryName", lineNum);
        NodeKind kind = NodeKind.fromLabel(requireString(m, "kind", lineNum));
        String name = requireString(m, "name", lineNum);
        String simpleName = requireString(m, "simpleName", lineNum);
        String ownerId = optionalString(m, "ownerId", lineNum);
        Set<String> modifiers = new LinkedHashSet<>(optionalStringList(m, "modifiers", lineNum));
        String returnType = optionalString(m, "returnType", lineNum);
        List<String> paramTypes = optionalStringList(m, "paramTypes", lineNum);
        List<String> recordComponents = optionalStringList(m, "recordComponents", lineNum);
        String fileStr = optionalString(m, "file", lineNum);
        Path file = fileStr == null ? null : Path.of(fileStr);
        long position = optionalLong(m, "position", lineNum);
        int line = optionalInt(m, "line", lineNum);
        int column = optionalInt(m, "column", lineNum);
        String sourceSet = optionalString(m, "sourceSet", lineNum);
        String module = optionalString(m, "module", lineNum);
        boolean external = optionalBoolean(m, "external", lineNum);
        boolean explicit = optionalBoolean(m, "explicit", lineNum);
        boolean suppressed = optionalBoolean(m, "suppressed", lineNum);
        boolean generated = optionalBoolean(m, "generated", lineNum);
        return new Node(
                id,
                binaryName,
                kind,
                name,
                simpleName,
                ownerId,
                modifiers,
                returnType,
                paramTypes,
                recordComponents,
                file,
                position,
                line,
                column,
                sourceSet,
                module,
                external,
                explicit,
                suppressed,
                generated);
    }

    private static Map<String, Object> encodeEdge(Edge e) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("type", "edge");
        if (e.fromId() != null) m.put("from", e.fromId());
        m.put("to", e.toId());
        m.put("kind", e.kind().label());
        if (e.file() != null) m.put("file", e.file().toString());
        if (e.line() != 0) m.put("line", e.line());
        if (e.column() != 0) m.put("column", e.column());
        if (e.sourceSet() != null) m.put("sourceSet", e.sourceSet());
        return m;
    }

    private static Edge decodeEdge(Map<String, Object> m, int lineNum) {
        String from = optionalString(m, "from", lineNum);
        String to = requireString(m, "to", lineNum);
        EdgeKind kind = EdgeKind.fromLabel(requireString(m, "kind", lineNum));
        String fileStr = optionalString(m, "file", lineNum);
        Path file = fileStr == null ? null : Path.of(fileStr);
        int line = optionalInt(m, "line", lineNum);
        int column = optionalInt(m, "column", lineNum);
        String sourceSet = optionalString(m, "sourceSet", lineNum);
        return new Edge(from, to, kind, file, line, column, sourceSet);
    }

    private static String requireString(Map<String, Object> m, String key, int lineNum) {
        Object val = m.get(key);
        if (val instanceof String s) return s;
        throw new IllegalArgumentException("Missing or non-string '" + key + "' at line " + lineNum);
    }

    private static String optionalString(Map<String, Object> m, String key, int lineNum) {
        Object val = m.get(key);
        if (val == null) return null;
        if (val instanceof String s) return s;
        throw new IllegalArgumentException("Expected string for '" + key + "' at line " + lineNum);
    }

    private static int requireInt(Map<String, Object> m, String key, int lineNum) {
        Object val = m.get(key);
        if (val instanceof Number n) return n.intValue();
        throw new IllegalArgumentException("Missing or non-number '" + key + "' at line " + lineNum);
    }

    private static int optionalInt(Map<String, Object> m, String key, int lineNum) {
        Object val = m.get(key);
        if (val == null) return 0;
        if (val instanceof Number n) return n.intValue();
        throw new IllegalArgumentException("Expected number for '" + key + "' at line " + lineNum);
    }

    private static long optionalLong(Map<String, Object> m, String key, int lineNum) {
        Object val = m.get(key);
        if (val == null) return 0L;
        if (val instanceof Number n) return n.longValue();
        throw new IllegalArgumentException("Expected number for '" + key + "' at line " + lineNum);
    }

    private static boolean optionalBoolean(Map<String, Object> m, String key, int lineNum) {
        Object val = m.get(key);
        if (val == null) return false;
        if (val instanceof Boolean b) return b;
        throw new IllegalArgumentException("Expected boolean for '" + key + "' at line " + lineNum);
    }

    private static List<String> optionalStringList(Map<String, Object> m, String key, int lineNum) {
        Object val = m.get(key);
        if (val == null) return List.of();
        if (!(val instanceof List<?> raw)) {
            throw new IllegalArgumentException("Expected array for '" + key + "' at line " + lineNum);
        }
        List<String> result = new ArrayList<>(raw.size());
        for (Object item : raw) {
            if (!(item instanceof String s)) {
                throw new IllegalArgumentException("Expected string element in '" + key + "' at line " + lineNum);
            }
            result.add(s);
        }
        return result;
    }
}
