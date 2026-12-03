package smartast4j.linter;

import org.junit.jupiter.api.Test;
import smartast4j.core.Edge;
import smartast4j.core.EdgeKind;
import smartast4j.core.Graph;
import smartast4j.core.GraphMerger;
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
                .addEdge(
                        new Edge("a.App#main(java.lang.String[])", "a.App#live()", EdgeKind.CALLS, FILE, 2, 40, "main"))
                .addEdge(new Edge("a.App#deadA()", "a.App#deadB()", EdgeKind.CALLS, FILE, 4, 20, "main"))
                .addEdge(new Edge(
                        "a.App#main(java.lang.String[])", "a.App#writeOnly", EdgeKind.WRITES, FILE, 2, 50, "main"))
                .addEdge(new Edge(
                        "a.AppTest#t()",
                        "a.App#testOnly()",
                        EdgeKind.CALLS,
                        Path.of("/src/test/a/AppTest.java"),
                        5,
                        9,
                        "test"))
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

    @Test
    void keepsCoreMethodAliveWhenCalledFromMergedApiModule() {
        Path coreFile = Path.of("/core/a/Helper.java");
        Path apiFile = Path.of("/api/b/ApiMain.java");

        Graph core = Graph.builder()
                .addNode(new Node(
                        "a.Helper",
                        "a.Helper",
                        NodeKind.CLASS,
                        "a.Helper",
                        "Helper",
                        null,
                        Set.of("public"),
                        null,
                        List.of(),
                        List.of(),
                        coreFile,
                        1,
                        1,
                        1,
                        "main",
                        ":core",
                        false,
                        true,
                        false,
                        false))
                .addNode(new Node(
                        "a.Helper#usedByApi()",
                        null,
                        NodeKind.METHOD,
                        "Helper.usedByApi()",
                        "usedByApi",
                        "a.Helper",
                        Set.of("public", "static"),
                        "void",
                        List.of(),
                        List.of(),
                        coreFile,
                        20,
                        2,
                        5,
                        "main",
                        ":core",
                        false,
                        true,
                        false,
                        false))
                .addNode(new Node(
                        "a.Helper#trulyUnused()",
                        null,
                        NodeKind.METHOD,
                        "Helper.trulyUnused()",
                        "trulyUnused",
                        "a.Helper",
                        Set.of("public", "static"),
                        "void",
                        List.of(),
                        List.of(),
                        coreFile,
                        40,
                        3,
                        5,
                        "main",
                        ":core",
                        false,
                        true,
                        false,
                        false))
                .build();

        Graph api = Graph.builder()
                .addNode(new Node(
                        "b.ApiMain",
                        "b.ApiMain",
                        NodeKind.CLASS,
                        "b.ApiMain",
                        "ApiMain",
                        null,
                        Set.of("public"),
                        null,
                        List.of(),
                        List.of(),
                        apiFile,
                        1,
                        1,
                        1,
                        "main",
                        ":api",
                        false,
                        true,
                        false,
                        false))
                .addNode(new Node(
                        "b.ApiMain#main(java.lang.String[])",
                        null,
                        NodeKind.METHOD,
                        "ApiMain.main(String[])",
                        "main",
                        "b.ApiMain",
                        Set.of("public", "static"),
                        "void",
                        List.of("java.lang.String[]"),
                        List.of(),
                        apiFile,
                        20,
                        2,
                        5,
                        "main",
                        ":api",
                        false,
                        true,
                        false,
                        false))
                .addNode(new Node(
                        "a.Helper#usedByApi()",
                        null,
                        NodeKind.METHOD,
                        "Helper.usedByApi()",
                        "usedByApi",
                        "a.Helper",
                        Set.of("public", "static"),
                        "void",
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
                        false))
                .addEdge(new Edge(
                        "b.ApiMain#main(java.lang.String[])",
                        "a.Helper#usedByApi()",
                        EdgeKind.CALLS,
                        apiFile,
                        2,
                        45,
                        "main"))
                .build();

        Graph merged = GraphMerger.merge(core, api);
        List<Reports.Finding> findings = DeadCodeAnalyzer.analyze(merged, new LintConfig());

        assertEquals(
                List.of("method Helper.trulyUnused() is never used"),
                findings.stream().map(Reports.Finding::message).toList());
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
