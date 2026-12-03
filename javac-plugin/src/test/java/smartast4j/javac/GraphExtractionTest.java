package smartast4j.javac;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import smartast4j.core.Edge;
import smartast4j.core.EdgeKind;
import smartast4j.core.Graph;
import smartast4j.core.GraphMerger;
import smartast4j.core.JsonlCodec;
import smartast4j.core.Node;
import smartast4j.core.NodeKind;
import smartast4j.linter.DeadCodeAnalyzer;
import smartast4j.linter.LintConfig;
import smartast4j.linter.Reports;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static smartast4j.javac.Harness.sources;
import static smartast4j.javac.Harness.sourcesUnder;

class GraphExtractionTest {

    @Test
    void extractsAllTypedEdgesWithCallSiteLocationsAndExternalStubs(@TempDir Path dir) {
        Path graphOut = dir.resolve("graph.jsonl");
        Map<String, String> src = sources("""
                package a;
                public interface Root {
                    void ping();
                }
                """, """
                package a;
                public interface Sub extends Root {
                }
                """, """
                package a;
                public abstract class Base implements Sub {
                    protected int count;
                    protected Base() { }
                    @Override public void ping() { }
                }
                """, """
                package a;
                import org.springframework.web.bind.annotation.RestController;
                import org.springframework.web.bind.annotation.GetMapping;
                @RestController
                public class App extends Base implements java.io.Serializable {
                    private static final long serialVersionUID = 1L;
                    private int state;
                    public App() {
                        super();
                        this.state = 1;
                        this.count += 2;
                        this.state++;
                    }
                    @GetMapping("/x")
                    public String handle() {
                        ping();
                        App other = new App();
                        java.util.function.Supplier<App> factory = App::new;
                        Runnable r = other::ping;
                        r.run();
                        Class<?> c = Base.class;
                        int total = this.state + other.count;
                        return java.util.List.of(factory.get(), c, total).toString();
                    }
                    @Override public void ping() { super.ping(); }
                }
                """);

        Harness.run(src, "graphOut=" + graphOut, "module=:app");
        assertTrue(Files.isRegularFile(graphOut));
        Graph graph = JsonlCodec.read(graphOut);

        // Module tagging on declared nodes, null on external stubs
        Node appNode = graph.node("a.App");
        assertNotNull(appNode);
        assertEquals(":app", appNode.module());
        assertEquals("main", appNode.sourceSet());
        assertFalse(appNode.external());

        // EXTENDS & IMPLEMENTS (class extends class, interface extends interface, class implements interface)
        assertHasEdge(graph, "a.Sub", "a.Root", EdgeKind.EXTENDS, "main", true);
        assertHasEdge(graph, "a.Base", "a.Sub", EdgeKind.IMPLEMENTS, "main", true);
        assertHasEdge(graph, "a.App", "a.Base", EdgeKind.EXTENDS, "main", true);
        assertHasEdge(graph, "a.App", "java.io.Serializable", EdgeKind.IMPLEMENTS, "main", true);

        // No duplicate REFERENCES edge for direct supertypes or declaration annotations
        assertFalse(hasEdge(graph, "a.App", "a.Base", EdgeKind.REFERENCES));
        assertFalse(hasEdge(graph, "a.App", "java.io.Serializable", EdgeKind.REFERENCES));
        assertFalse(
                hasEdge(graph, "a.App", "org.springframework.web.bind.annotation.RestController", EdgeKind.REFERENCES));

        // OVERRIDES (declared and external)
        assertHasEdge(graph, "a.Base#ping()", "a.Root#ping()", EdgeKind.OVERRIDES, "main", true);
        assertHasEdge(graph, "a.App#ping()", "a.Base#ping()", EdgeKind.OVERRIDES, "main", true);
        assertHasEdge(graph, "a.App#ping()", "a.Root#ping()", EdgeKind.OVERRIDES, "main", true);

        // ANNOTATED_WITH + transitive meta-annotations
        assertHasEdge(
                graph,
                "a.App",
                "org.springframework.web.bind.annotation.RestController",
                EdgeKind.ANNOTATED_WITH,
                "main",
                true);
        assertHasEdge(
                graph,
                "org.springframework.web.bind.annotation.RestController",
                "org.springframework.stereotype.Controller",
                EdgeKind.ANNOTATED_WITH,
                null,
                false);
        assertHasEdge(
                graph,
                "org.springframework.stereotype.Controller",
                "org.springframework.stereotype.Component",
                EdgeKind.ANNOTATED_WITH,
                null,
                false);
        assertHasEdge(
                graph,
                "a.App#handle()",
                "org.springframework.web.bind.annotation.GetMapping",
                EdgeKind.ANNOTATED_WITH,
                "main",
                true);
        assertHasEdge(
                graph,
                "org.springframework.web.bind.annotation.GetMapping",
                "org.springframework.web.bind.annotation.RequestMapping",
                EdgeKind.ANNOTATED_WITH,
                null,
                false);

        // CALLS (method call, super(), super.ping(), method reference, external method call)
        assertHasEdge(graph, "a.App#App()", "a.Base#Base()", EdgeKind.CALLS, "main", true);
        assertHasEdge(graph, "a.App#handle()", "a.App#ping()", EdgeKind.CALLS, "main", true);
        assertHasEdge(graph, "a.App#handle()", "java.lang.Runnable#run()", EdgeKind.CALLS, "main", true);
        assertHasEdge(graph, "a.App#ping()", "a.Base#ping()", EdgeKind.CALLS, "main", true);

        // INSTANTIATES (new App() and App::new)
        List<Edge> instantiations = graph.outgoing("a.App#handle()").stream()
                .filter(e -> e.kind() == EdgeKind.INSTANTIATES && "a.App#App()".equals(e.toId()))
                .toList();
        assertEquals(2, instantiations.size()); // new App() and App::new at distinct lines
        assertTrue(
                instantiations.stream().allMatch(e -> e.line() > 0 && e.column() > 0 && "main".equals(e.sourceSet())));

        // WRITES (assignment, compound assignment, increment)
        List<Edge> writesState = graph.outgoing("a.App#App()").stream()
                .filter(e -> e.kind() == EdgeKind.WRITES && "a.App#state".equals(e.toId()))
                .toList();
        assertEquals(2, writesState.size()); // this.state = 1 and this.state++
        assertHasEdge(graph, "a.App#App()", "a.Base#count", EdgeKind.WRITES, "main", true);
        assertFalse(hasEdge(graph, "a.App#App()", "a.App#state", EdgeKind.READS));

        // READS
        assertHasEdge(graph, "a.App#handle()", "a.App#state", EdgeKind.READS, "main", true);
        assertHasEdge(graph, "a.App#handle()", "a.Base#count", EdgeKind.READS, "main", true);

        // REFERENCES (class literal Base.class, types)
        assertHasEdge(graph, "a.App#handle()", "a.Base", EdgeKind.REFERENCES, "main", true);
        assertHasEdge(graph, "a.App#handle()", "java.lang.String", EdgeKind.REFERENCES, "main", true);

        // External stubs emitted with external=true, metadata, and owner stubs
        Node runnable = graph.node("java.lang.Runnable");
        assertNotNull(runnable);
        assertTrue(runnable.external());
        assertEquals(NodeKind.INTERFACE, runnable.kind());
        assertNull(runnable.sourceSet());
        assertNull(runnable.module());

        Node runnableRun = graph.node("java.lang.Runnable#run()");
        assertNotNull(runnableRun);
        assertTrue(runnableRun.external());
        assertEquals("java.lang.Runnable", runnableRun.ownerId());
        assertEquals("void", runnableRun.returnType());

        Node component = graph.node("org.springframework.stereotype.Component");
        assertNotNull(component);
        assertTrue(component.external());
        assertEquals(NodeKind.ANNOTATION, component.kind());

        // No synthetic junk nodes (this, super, class, Array#length, anonymous #())
        for (Node n : graph.nodes()) {
            assertFalse(n.id().startsWith("#"), "anonymous node leaked: " + n.id());
            assertFalse(n.id().endsWith("#this"), "synthetic this leaked: " + n.id());
            assertFalse(n.id().endsWith("#super"), "synthetic super leaked: " + n.id());
            assertFalse(n.id().endsWith("#class"), "synthetic .class leaked: " + n.id());
            assertFalse(n.id().equals("Array#length"), "synthetic Array#length leaked");
        }
    }

    @Test
    void expandsExternalSupertypesAndTracksMultilineCallSites(@TempDir Path dir) {
        Path graphOut = dir.resolve("graph.jsonl");
        Map<String, String> src = sources("""
                package a;
                import java.util.ArrayList;
                public class MyList extends ArrayList<String> {
                    public static void main(String[] args) {
                        int n = args.length;
                        MyList list = new MyList();
                        list
                            .add("hi");
                        Runnable r = new Runnable() {
                            @Override public void run() { list.clear(); }
                        };
                        r.run();
                    }
                }
                """);

        Harness.run(src, "graphOut=" + graphOut);
        Graph graph = JsonlCodec.read(graphOut);

        // External supertype expansion: MyList -> ArrayList -> AbstractList -> List -> Collection -> Iterable
        assertHasEdge(graph, "a.MyList", "java.util.ArrayList", EdgeKind.EXTENDS, "main", true);
        assertHasEdge(graph, "java.util.ArrayList", "java.util.AbstractList", EdgeKind.EXTENDS, null, false);
        assertHasEdge(graph, "java.util.ArrayList", "java.util.List", EdgeKind.IMPLEMENTS, null, false);
        assertHasEdge(graph, "java.util.List", "java.util.Collection", EdgeKind.EXTENDS, null, false);
        assertNotNull(graph.node("java.util.Collection"));
        assertTrue(graph.node("java.util.Collection").external());

        // Multiline call site points at .add on line 8, not list on line 7
        Edge addCall = graph.outgoing("a.MyList#main(java.lang.String[])").stream()
                .filter(e -> e.kind() == EdgeKind.CALLS && e.toId().startsWith("java.util.ArrayList#add("))
                .findFirst()
                .orElseThrow();
        assertEquals(8, addCall.line());

        // Anonymous class body call folded into main(), no anonymous node created
        assertTrue(graph.outgoing("a.MyList#main(java.lang.String[])").stream()
                .anyMatch(e -> e.kind() == EdgeKind.CALLS && e.toId().equals("java.util.ArrayList#clear()")));
        assertTrue(graph.nodes().stream().noneMatch(n -> n.id().startsWith("#") || n.id().equals("Array#length")));
    }

    @Test
    void emitsTestDeclarationNodesAndAttributedTestEdges(@TempDir Path dir) {
        Path graphOut = dir.resolve("graph.jsonl");
        Map<String, String> src = new LinkedHashMap<>(sources("""
                package a;
                public class Calculator {
                    public int add(int x, int y) { return x + y; }
                }
                """));
        src.putAll(sourcesUnder("test", """
                package a;
                public class CalculatorTest {
                    void testAdd() {
                        Calculator calc = new Calculator();
                        calc.add(1, 2);
                    }
                }
                """));
        src.putAll(sourcesUnder("integrationTest", """
                package a;
                class CalculatorIT {
                    void verify() { new Calculator().add(3, 4); }
                }
                """));

        Harness.run(
                src,
                "testSourceSet.test=/src/test",
                "testSourceSet.integrationTest=/src/integrationTest",
                "graphOut=" + graphOut);
        Graph graph = JsonlCodec.read(graphOut);

        Node testClass = graph.node("a.CalculatorTest");
        assertNotNull(testClass);
        assertEquals("test", testClass.sourceSet());
        assertFalse(testClass.external());
        assertFalse(testClass.isMain());
        assertTrue(testClass.explicit());

        Node testMethod = graph.node("a.CalculatorTest#testAdd()");
        assertNotNull(testMethod);
        assertEquals("test", testMethod.sourceSet());
        assertEquals("a.CalculatorTest", testMethod.ownerId());

        Node itMethod = graph.node("a.CalculatorIT#verify()");
        assertNotNull(itMethod);
        assertEquals("integrationTest", itMethod.sourceSet());

        // Test edges carry real fromId, call-site line:col, and sourceSet
        Edge unitCall = assertHasEdge(
                graph, "a.CalculatorTest#testAdd()", "a.Calculator#add(int,int)", EdgeKind.CALLS, "test", true);
        assertEquals(Path.of("/src/test/a/CalculatorTest.java"), unitCall.file());
        assertEquals(5, unitCall.line());

        Edge itCall = assertHasEdge(
                graph, "a.CalculatorIT#verify()", "a.Calculator#add(int,int)", EdgeKind.CALLS, "integrationTest", true);
        assertEquals(Path.of("/src/integrationTest/a/CalculatorIT.java"), itCall.file());
        assertEquals(3, itCall.line());
    }

    @Test
    void multiModuleGraphsMergeCleanlyForCrossModuleDeadCodeAnalysis(@TempDir Path dir) {
        Path coreGraphFile = dir.resolve("core/graph.jsonl");
        Path apiGraphFile = dir.resolve("api/graph.jsonl");

        // Compile :core on its own
        Map<String, String> coreSrc = sources("""
                package core;
                public class Greeting {
                    public static String hello() { return "hi"; }
                    public static String unused() { return "bye"; }
                }
                """);
        // Write core classes to a temp dir so :api can compile against :core's bytecode
        Path coreClasses = dir.resolve("core-classes");
        Harness.runWithClassesOut(coreSrc, coreClasses, List.of(), "graphOut=" + coreGraphFile, "module=:core");

        // Compile :api against :core classes
        Map<String, String> apiSrc = sources("""
                package api;
                import core.Greeting;
                public class Main {
                    public static void main(String[] args) {
                        System.out.println(Greeting.hello());
                    }
                }
                """);
        Harness.runWithClassesOut(
                apiSrc, dir.resolve("api-classes"), List.of(coreClasses), "graphOut=" + apiGraphFile, "module=:api");

        Graph coreGraph = JsonlCodec.read(coreGraphFile);
        Graph apiGraph = JsonlCodec.read(apiGraphFile);

        // In :api alone, core.Greeting#hello() is an external stub
        assertTrue(apiGraph.node("core.Greeting#hello()").external());
        // In :core alone, core.Greeting#hello() is declared
        assertFalse(coreGraph.node("core.Greeting#hello()").external());

        Graph merged = GraphMerger.merge(coreGraph, apiGraph);
        assertFalse(merged.node("core.Greeting#hello()").external());
        assertEquals(":core", merged.node("core.Greeting#hello()").module());
        assertEquals(":api", merged.node("api.Main#main(java.lang.String[])").module());

        Set<String> findings = DeadCodeAnalyzer.analyze(merged, new LintConfig()).stream()
                .map(Reports.Finding::message)
                .collect(Collectors.toSet());
        assertEquals(Set.of("method Greeting.unused() is never used"), findings);
    }

    @Test
    void doesNotWriteGraphWhenCompilationFails(@TempDir Path dir) {
        Path graphOut = dir.resolve("broken/graph.jsonl");
        Harness.run(sources("""
                package a;
                public class Broken { void f() { missing(); } }
                """), "graphOut=" + graphOut);
        assertFalse(Files.exists(graphOut));
    }

    @Test
    void lintFalseWritesGraphWithoutEmittingFindingsOrReports(@TempDir Path dir) {
        Path graphOut = dir.resolve("index/graph.jsonl");
        Path reportOut = dir.resolve("index/report.txt");
        Harness.Result result =
                Harness.run(sources("""
                package a;
                public class Unused {
                    public void dead() {}
                }
                """), "graphOut=" + graphOut, "report=" + reportOut, "module=:core", "lint=false");

        assertTrue(result.errors().isEmpty(), () -> "Unexpected errors: " + result.errors());
        assertTrue(result.findings().isEmpty(), () -> "Expected no lint warnings: " + result.findings());
        assertFalse(Files.exists(reportOut));
        assertTrue(Files.isRegularFile(graphOut));

        Graph graph = JsonlCodec.read(graphOut);
        Node dead = graph.node("a.Unused#dead()");
        assertNotNull(dead);
        assertEquals(":core", dead.module());
        assertEquals("main", dead.sourceSet());
        assertFalse(dead.external());
    }

    private static Edge assertHasEdge(
            Graph graph, String from, String to, EdgeKind kind, String sourceSet, boolean expectLocation) {
        Edge match = graph.outgoing(from).stream()
                .filter(e -> to.equals(e.toId())
                        && kind == e.kind()
                        && (sourceSet == null ? e.sourceSet() == null : sourceSet.equals(e.sourceSet())))
                .findFirst()
                .orElseThrow(() -> new AssertionError("Expected edge " + from + " -[" + kind.label() + ", " + sourceSet
                        + "]-> " + to + "\nActual outgoing from " + from + ": " + graph.outgoing(from)));
        if (expectLocation) {
            assertNotNull(match.file(), "Expected file on " + match);
            assertTrue(match.line() > 0, "Expected line > 0 on " + match);
            assertTrue(match.column() > 0, "Expected col > 0 on " + match);
        }
        return match;
    }

    private static boolean hasEdge(Graph graph, String from, String to, EdgeKind kind) {
        return graph.outgoing(from).stream().anyMatch(e -> to.equals(e.toId()) && kind == e.kind());
    }
}
