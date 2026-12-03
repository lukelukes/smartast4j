package smartast4j.linter;

import org.junit.jupiter.api.Test;
import smartast4j.core.Edge;
import smartast4j.core.EdgeKind;
import smartast4j.core.Graph;
import smartast4j.core.Node;
import smartast4j.core.NodeKind;

import java.nio.file.Path;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;

class DeadCodeAnalyzerTest {
    private static final Path FILE = Path.of("/src/a/App.java");

    @Test
    void analyzesPureGraphWithoutJavac() {
        Graph graph = Graph.builder()
                .addNode(type("a.App", 1, 1))
                .addNode(method(
                        "a.App#main(java.lang.String[])",
                        "a.App",
                        "main",
                        "App.main(String[])",
                        Set.of("public", "static"),
                        "void",
                        List.of("java.lang.String[]"),
                        2))
                .addNode(method("a.App#live()", "a.App", "live", "App.live()", Set.of("static"), "void", List.of(), 3))
                .addNode(method("a.App#deadA()", "a.App", "deadA", "App.deadA()", Set.of(), "void", List.of(), 4))
                .addNode(method("a.App#deadB()", "a.App", "deadB", "App.deadB()", Set.of(), "void", List.of(), 5))
                .addNode(method(
                        "a.App#testOnly()", "a.App", "testOnly", "App.testOnly()", Set.of(), "void", List.of(), 6))
                .addNode(field("a.App#writeOnly", "a.App", "writeOnly", "App.writeOnly", 7))
                .addEdge(new Edge("a.App#main(java.lang.String[])", "a.App#live()", EdgeKind.REFERENCES, "main"))
                .addEdge(new Edge("a.App#deadA()", "a.App#deadB()", EdgeKind.REFERENCES, "main"))
                .addEdge(new Edge(null, "a.App#writeOnly", EdgeKind.WRITES, "main"))
                .addEdge(new Edge(null, "a.App#testOnly()", EdgeKind.REFERENCES, "test"))
                .build();

        List<Reports.Finding> findings = DeadCodeAnalyzer.analyze(graph, new LintConfig());

        assertEquals(
                List.of(
                        "method App.deadA() is never used",
                        "method App.deadB() is only used by unused code",
                        "method App.testOnly() is only used from tests (test)",
                        "field App.writeOnly is assigned but never read"),
                findings.stream().map(Reports.Finding::message).toList());
    }

    @Test
    void followsMetaAnnotationEdgesInPureGraph() {
        Graph graph = Graph.builder()
                .addNode(type("a.MyController", 1, 1))
                .addNode(method(
                        "a.MyController#handle()",
                        "a.MyController",
                        "handle",
                        "MyController.handle()",
                        Set.of("public"),
                        "void",
                        List.of(),
                        2))
                .addEdge(new Edge("a.MyController#handle()", "a.CustomGet", EdgeKind.ANNOTATED_WITH, null))
                .addEdge(new Edge(
                        "a.CustomGet",
                        "org.springframework.web.bind.annotation.RequestMapping",
                        EdgeKind.ANNOTATED_WITH,
                        null))
                .addEdge(new Edge("a.MyController#handle()", "a.MyController", EdgeKind.REFERENCES, "main"))
                .build();

        assertEquals(List.of(), DeadCodeAnalyzer.analyze(graph, new LintConfig()));
    }

    private static Node type(String id, long pos, int line) {
        String simple = id.substring(id.lastIndexOf('.') + 1);
        return new Node(
                id,
                id,
                NodeKind.CLASS,
                id,
                simple,
                null,
                Set.of("public"),
                null,
                List.of(),
                List.of(),
                FILE,
                pos,
                line,
                1,
                "main",
                false,
                true,
                false,
                false);
    }

    private static Node method(
            String id,
            String ownerId,
            String simple,
            String name,
            Set<String> mods,
            String returnType,
            List<String> params,
            int line) {
        return new Node(
                id,
                null,
                NodeKind.METHOD,
                name,
                simple,
                ownerId,
                mods,
                returnType,
                params,
                List.of(),
                FILE,
                line * 10L,
                line,
                5,
                "main",
                false,
                true,
                false,
                false);
    }

    private static Node field(String id, String ownerId, String simple, String name, int line) {
        return new Node(
                id,
                null,
                NodeKind.FIELD,
                name,
                simple,
                ownerId,
                Set.of("private"),
                null,
                List.of(),
                List.of(),
                FILE,
                line * 10L,
                line,
                5,
                "main",
                false,
                true,
                false,
                false);
    }
}
