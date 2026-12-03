package smartast4j.core;

import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GraphTest {
    @Test
    void declaredNodeReplacesExternalStub() {
        Node externalStub = new Node(
                "a.Foo",
                "a.Foo",
                NodeKind.CLASS,
                "a.Foo",
                "Foo",
                null,
                Set.of("public"),
                null,
                List.of(),
                List.of(),
                null,
                0,
                0,
                0,
                null,
                true,
                false,
                false,
                false);
        Node declared = new Node(
                "a.Foo",
                "a.Foo",
                NodeKind.CLASS,
                "a.Foo",
                "Foo",
                null,
                Set.of("public"),
                null,
                List.of(),
                List.of(),
                Path.of("/src/a/Foo.java"),
                10,
                2,
                14,
                "main",
                false,
                true,
                false,
                false);

        Graph graph = Graph.builder()
                .addNode(externalStub)
                .addNode(declared)
                .addEdge(new Edge("a.Bar#m()", "a.Foo", EdgeKind.REFERENCES, "main"))
                .build();

        assertFalse(graph.node("a.Foo").external());
        assertTrue(graph.node("a.Foo").isMain());
        assertEquals(1, graph.incoming("a.Foo").size());
        assertEquals(1, graph.outgoing("a.Bar#m()").size());
    }

    @Test
    void locatedEdgeSubsumesUnlocatedEdgeWithSameTriple() {
        Edge unlocated = new Edge("a.Sub", "a.Base", EdgeKind.EXTENDS, null);
        Edge located = new Edge("a.Sub", "a.Base", EdgeKind.EXTENDS, Path.of("/src/a/Sub.java"), 3, 20, "main");

        Graph g1 = Graph.builder().addEdge(unlocated).addEdge(located).build();
        Graph g2 = Graph.builder().addEdge(located).addEdge(unlocated).build();

        assertEquals(List.of(located), g1.edges());
        assertEquals(List.of(located), g2.edges());
    }

    @Test
    void jsonEscapesAndParsesAllValueTypes() {
        StringBuilder sb = new StringBuilder();
        Json.string("q\"b\\n\n\t\u0001é", sb);
        assertEquals("\"q\\\"b\\\\n\\n\\t\\u0001é\"", sb.toString());

        Map<String, Object> map = new LinkedHashMap<>();
        map.put("str", "hello\n\"world\"\\\u0007");
        map.put("int", 42L);
        map.put("neg", -7L);
        map.put("flt", 3.5);
        map.put("boolT", true);
        map.put("boolF", false);
        map.put("nil", null);
        map.put("arr", List.of("a", 1L, true));
        map.put("emptyObj", Map.of());
        map.put("emptyArr", List.of());

        String compact = Json.writeCompact(map);
        assertFalse(compact.contains("\n"));
        Map<String, Object> parsed = Json.parseObject(compact);
        assertEquals(map, parsed);
        assertNull(parsed.get("nil"));
    }

    @Test
    void jsonRejectsMalformedInput() {
        assertThrows(IllegalArgumentException.class, () -> Json.parse(""));
        assertThrows(IllegalArgumentException.class, () -> Json.parse("{\"a\":1} trailing"));
        assertThrows(IllegalArgumentException.class, () -> Json.parse("\"unterminated"));
        assertThrows(IllegalArgumentException.class, () -> Json.parse("{\"a\":}"));
    }
}
