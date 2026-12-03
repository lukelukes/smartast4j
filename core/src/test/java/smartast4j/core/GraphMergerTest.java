package smartast4j.core;

import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GraphMergerTest {

    @Test
    void declaredNodeReplacesExternalStubRegardlessOfMergeOrder() {
        Node coreDeclared = new Node(
                "a.Service",
                "a.Service",
                NodeKind.INTERFACE,
                "a.Service",
                "Service",
                null,
                Set.of("public"),
                null,
                List.of(),
                List.of(),
                Path.of("/core/src/main/java/a/Service.java"),
                20,
                2,
                18,
                "main",
                ":core",
                false,
                true,
                false,
                false);
        Node apiExternalStub = new Node(
                "a.Service",
                "a.Service",
                NodeKind.INTERFACE,
                "a.Service",
                "Service",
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
                null,
                true,
                false,
                false,
                false);
        Node apiImpl = new Node(
                "b.ServiceImpl",
                "b.ServiceImpl",
                NodeKind.CLASS,
                "b.ServiceImpl",
                "ServiceImpl",
                null,
                Set.of("public"),
                null,
                List.of(),
                List.of(),
                Path.of("/api/src/main/java/b/ServiceImpl.java"),
                25,
                2,
                14,
                "main",
                ":api",
                false,
                true,
                false,
                false);

        Graph core = Graph.builder()
                .addNode(coreDeclared)
                .addEdge(new Edge(
                        "a.Service",
                        "a.Base",
                        EdgeKind.EXTENDS,
                        Path.of("/core/src/main/java/a/Service.java"),
                        2,
                        34,
                        "main"))
                .build();

        Graph api = Graph.builder()
                .addNode(apiImpl)
                .addNode(apiExternalStub)
                .addEdge(new Edge(
                        "b.ServiceImpl",
                        "a.Service",
                        EdgeKind.IMPLEMENTS,
                        Path.of("/api/src/main/java/b/ServiceImpl.java"),
                        2,
                        37,
                        "main"))
                // Unlocated supertype expansion from compiling :api against :core bytecode
                .addEdge(new Edge("a.Service", "a.Base", EdgeKind.EXTENDS, null))
                .build();

        Graph mergedApiFirst = GraphMerger.merge(api, core);
        Graph mergedCoreFirst = GraphMerger.merge(core, api);

        for (Graph merged : List.of(mergedApiFirst, mergedCoreFirst)) {
            Node service = merged.node("a.Service");
            assertFalse(service.external());
            assertEquals(":core", service.module());
            assertEquals("main", service.sourceSet());
            assertEquals(Path.of("/core/src/main/java/a/Service.java"), service.file());

            // Located EXTENDS edge from :core subsumes the unlocated one from :api
            List<Edge> serviceOut = merged.outgoing("a.Service");
            assertEquals(1, serviceOut.size());
            assertEquals(
                    Path.of("/core/src/main/java/a/Service.java"),
                    serviceOut.get(0).file());
            assertEquals("main", serviceOut.get(0).sourceSet());

            // Cross-module IMPLEMENTS edge is intact
            assertEquals(1, merged.incoming("a.Service").size());
            assertEquals("b.ServiceImpl", merged.incoming("a.Service").get(0).fromId());
        }
    }

    @Test
    void mergeByModuleTagsUntaggedDeclaredNodesButLeavesExternalStubsUntagged() {
        Node coreNode = new Node(
                "a.Core",
                "a.Core",
                NodeKind.CLASS,
                "a.Core",
                "Core",
                null,
                Set.of("public"),
                null,
                List.of(),
                List.of(),
                Path.of("/core/Core.java"),
                1,
                1,
                1,
                "main",
                false,
                true,
                false,
                false);
        Node extNode = new Node(
                "java.lang.String",
                "java.lang.String",
                NodeKind.CLASS,
                "java.lang.String",
                "String",
                null,
                Set.of("public", "final"),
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

        Map<String, Graph> byModule = new LinkedHashMap<>();
        byModule.put(":core", Graph.builder().addNode(coreNode).addNode(extNode).build());

        Graph merged = GraphMerger.merge(byModule);
        assertEquals(":core", merged.node("a.Core").module());
        assertTrue(merged.node("java.lang.String").external());
        assertEquals(null, merged.node("java.lang.String").module());
    }

    @Test
    void preservesDistinctCallSitesAcrossModules() {
        Edge call1 = new Edge("a.Caller#m()", "a.Target#t()", EdgeKind.CALLS, Path.of("/a/Caller.java"), 10, 9, "main");
        Edge call2 = new Edge("a.Caller#m()", "a.Target#t()", EdgeKind.CALLS, Path.of("/a/Caller.java"), 15, 9, "main");
        Edge dupCall1 =
                new Edge("a.Caller#m()", "a.Target#t()", EdgeKind.CALLS, Path.of("/a/Caller.java"), 10, 9, "main");

        Graph g1 = Graph.builder().addEdge(call1).addEdge(call2).build();
        Graph g2 = Graph.builder().addEdge(dupCall1).build();

        Graph merged = GraphMerger.merge(g1, g2);
        assertEquals(2, merged.edges().size());
    }
}
