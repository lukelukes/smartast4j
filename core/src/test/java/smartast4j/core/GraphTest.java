package smartast4j.core;

import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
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
    void jsonEscapesSpecialCharacters() {
        StringBuilder sb = new StringBuilder();
        Json.string("q\"b\\n\n\t\u0001é", sb);
        assertEquals("\"q\\\"b\\\\n\\n\\t\\u0001é\"", sb.toString());
    }
}
