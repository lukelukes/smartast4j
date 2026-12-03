package smartast4j.core;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class JsonlCodecTest {

    @Test
    void roundTripsAllNodeKindsEdgeKindsAndMetadata(@TempDir Path tempDir) {
        Node cls = new Node(
                "com.acme.App",
                "com.acme.App",
                NodeKind.CLASS,
                "com.acme.App",
                "App",
                null,
                Set.of("public", "final"),
                null,
                List.of(),
                List.of(),
                Path.of("/repo/core/src/main/java/com/acme/App.java"),
                42,
                4,
                14,
                "main",
                ":core",
                false,
                true,
                false,
                false);
        Node nested = new Node(
                "com.acme.App.Inner",
                "com.acme.App$Inner",
                NodeKind.RECORD,
                "com.acme.App.Inner",
                "Inner",
                "com.acme.App",
                Set.of("public", "static"),
                null,
                List.of(),
                List.of("id", "label"),
                Path.of("/repo/core/src/main/java/com/acme/App.java"),
                120,
                8,
                19,
                "main",
                ":core",
                false,
                true,
                true,
                true);
        Node method = new Node(
                "com.acme.App#run(java.lang.String)",
                null,
                NodeKind.METHOD,
                "App.run(String)",
                "run",
                "com.acme.App",
                Set.of("public"),
                "java.lang.String",
                List.of("java.lang.String"),
                List.of(),
                Path.of("/repo/core/src/main/java/com/acme/App.java"),
                200,
                12,
                19,
                "main",
                ":core",
                false,
                true,
                false,
                false);
        Node testClass = new Node(
                "com.acme.AppTest",
                "com.acme.AppTest",
                NodeKind.CLASS,
                "com.acme.AppTest",
                "AppTest",
                null,
                Set.of(),
                null,
                List.of(),
                List.of(),
                Path.of("/repo/core/src/test/java/com/acme/AppTest.java"),
                18,
                2,
                7,
                "test",
                ":core",
                false,
                true,
                false,
                false);
        Node external = new Node(
                "java.lang.Runnable",
                "java.lang.Runnable",
                NodeKind.INTERFACE,
                "java.lang.Runnable",
                "Runnable",
                null,
                Set.of("public", "abstract"),
                null,
                List.of(),
                List.of(),
                null,
                0,
                0,
                0,
                null,
                null,
                true,
                false,
                false,
                false);

        Path appFile = Path.of("/repo/core/src/main/java/com/acme/App.java");
        Path testFile = Path.of("/repo/core/src/test/java/com/acme/AppTest.java");

        Graph original = Graph.builder()
                .addNode(cls)
                .addNode(nested)
                .addNode(method)
                .addNode(testClass)
                .addNode(external)
                .addEdge(new Edge("com.acme.App", "java.lang.Runnable", EdgeKind.IMPLEMENTS, appFile, 4, 29, "main"))
                .addEdge(new Edge("com.acme.App", "com.acme.Base", EdgeKind.EXTENDS, appFile, 4, 20, "main"))
                .addEdge(new Edge(
                        "com.acme.App#run(java.lang.String)",
                        "java.lang.Runnable#run()",
                        EdgeKind.OVERRIDES,
                        appFile,
                        12,
                        19,
                        "main"))
                .addEdge(new Edge(
                        "com.acme.App",
                        "org.springframework.stereotype.Service",
                        EdgeKind.ANNOTATED_WITH,
                        appFile,
                        3,
                        1,
                        "main"))
                .addEdge(new Edge(
                        "org.springframework.stereotype.Service",
                        "org.springframework.stereotype.Component",
                        EdgeKind.ANNOTATED_WITH,
                        null))
                .addEdge(new Edge(
                        "com.acme.AppTest",
                        "com.acme.App#run(java.lang.String)",
                        EdgeKind.CALLS,
                        testFile,
                        5,
                        12,
                        "test"))
                .addEdge(new Edge(
                        "com.acme.AppTest", "com.acme.App#App()", EdgeKind.INSTANTIATES, testFile, 5, 5, "test"))
                .addEdge(new Edge(
                        "com.acme.App#run(java.lang.String)",
                        "com.acme.App#count",
                        EdgeKind.READS,
                        appFile,
                        13,
                        16,
                        "main"))
                .addEdge(new Edge(
                        "com.acme.App#run(java.lang.String)",
                        "com.acme.App#count",
                        EdgeKind.WRITES,
                        appFile,
                        14,
                        9,
                        "main"))
                .addEdge(new Edge(
                        "com.acme.App#run(java.lang.String)",
                        "java.lang.String",
                        EdgeKind.REFERENCES,
                        appFile,
                        12,
                        12,
                        "main"))
                .build();

        Path out = tempDir.resolve("nested/graph.jsonl");
        JsonlCodec.write(original, out);
        Graph loaded = JsonlCodec.read(out);

        assertEquals(original.nodeMap(), loaded.nodeMap());
        assertEquals(Set.copyOf(original.edges()), Set.copyOf(loaded.edges()));
        assertEquals(original.edges().size(), loaded.edges().size());
        assertEquals(JsonlCodec.toJsonl(original), JsonlCodec.toJsonl(loaded));
    }

    @Test
    void handlesSpecialCharactersAndUnicodeInPathsAndNames() {
        Node node = new Node(
                "pkg.Café",
                "pkg.Café",
                NodeKind.CLASS,
                "pkg.Café",
                "Café",
                null,
                Set.of("public"),
                null,
                List.of(),
                List.of(),
                Path.of("/tmp/dir with \"quotes\" and \\ slash/Café.java"),
                5,
                1,
                1,
                "main",
                ":café",
                false,
                true,
                false,
                false);
        Graph graph = Graph.builder().addNode(node).build();

        String jsonl = JsonlCodec.toJsonl(graph);
        assertEquals(2, jsonl.lines().count()); // header + 1 node, no embedded newlines
        Graph decoded = JsonlCodec.fromJsonl(jsonl);
        assertEquals(node, decoded.node("pkg.Café"));
    }

    @Test
    void rejectsUnsupportedSchemaVersionAndMalformedJsonl() {
        assertThrows(
                IllegalArgumentException.class,
                () -> JsonlCodec.fromJsonl("{\"type\":\"header\",\"schemaVersion\":99}\n"));
        assertThrows(IllegalArgumentException.class, () -> JsonlCodec.fromJsonl("{\"type\":\"unknown\"}\n"));
        assertThrows(IllegalArgumentException.class, () -> JsonlCodec.fromJsonl("{not valid json}\n"));
    }

    @Test
    void emptyGraphRoundTrips() {
        Graph empty = Graph.builder().build();
        String jsonl = JsonlCodec.toJsonl(empty);
        assertTrue(jsonl.contains("\"schemaVersion\":1"));
        Graph loaded = JsonlCodec.fromJsonl(jsonl);
        assertTrue(loaded.nodes().isEmpty());
        assertTrue(loaded.edges().isEmpty());
    }
}
