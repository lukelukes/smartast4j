package smartast4j.linter;

import smartast4j.core.Edge;
import smartast4j.core.EdgeKind;
import smartast4j.core.Graph;
import smartast4j.core.Node;
import smartast4j.core.NodeKind;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Stream;

/**
 * Pure graph-based dead-code analyzer: walks reachability from entry points over a {@link Graph} and reports
 * unreachable production declarations.
 */
public final class DeadCodeAnalyzer {
    private DeadCodeAnalyzer() {}

    public static List<Reports.Finding> analyze(Graph graph, LintConfig config) {
        Set<String> declaredMain = new LinkedHashSet<>();
        for (Node node : graph.nodes()) {
            if (node.isMain()) declaredMain.add(node.id());
        }

        Map<String, Set<String>> refGraph = new HashMap<>();
        Set<String> referencedInMain = new HashSet<>();
        Set<String> written = new HashSet<>();
        Map<String, Set<String>> testReferences = new HashMap<>();

        for (Edge e : graph.edges()) {
            if (isUsageEdge(e.kind())) {
                if ("main".equals(e.sourceSet())) {
                    if (e.fromId() != null && e.toId() != null && !e.fromId().equals(e.toId())) {
                        addEdge(refGraph, e.fromId(), e.toId());
                        referencedInMain.add(e.toId());
                    }
                } else if (e.sourceSet() != null && e.toId() != null) {
                    testReferences
                            .computeIfAbsent(e.toId(), k -> new TreeSet<>())
                            .add(e.sourceSet());
                }
            } else if (e.kind() == EdgeKind.WRITES && "main".equals(e.sourceSet()) && e.toId() != null) {
                written.add(e.toId());
            }
        }

        Map<String, Map<Set<String>, Boolean>> annotationMatchCache = new HashMap<>();
        Set<String> roots = new HashSet<>();
        Map<String, List<String>> keptWithOwner = new HashMap<>();
        Set<String> needsOwner = new HashSet<>();
        Set<String> resourceClasses = resourceEntryClasses(config.resourceDirs());

        for (String id : declaredMain) {
            Node node = graph.node(id);
            String ownerId = node.ownerId();
            Node owner = ownerId != null ? graph.node(ownerId) : null;

            if (node.kind().isType()) {
                boolean listed = isResourceListed(node, resourceClasses);
                if (listed
                        || annotated(graph, id, config.entryPointAnnotations(), annotationMatchCache)
                        || annotated(graph, id, config.keepAllMembersAnnotations(), annotationMatchCache)
                        || annotated(graph, id, config.instantiatedAnnotations(), annotationMatchCache)) {
                    roots.add(id);
                }
                if (ownerId != null) addEdge(refGraph, id, ownerId); // a used nested type keeps its outer type
                continue;
            }

            boolean keep = false;
            if (annotated(graph, id, config.entryPointAnnotations(), annotationMatchCache)
                    || (node.kind() != NodeKind.FIELD
                            && annotated(graph, id, config.injectionAnnotations(), annotationMatchCache))
                    || isMainMethod(node)) {
                roots.add(id);
            }
            if (node.kind() == NodeKind.FIELD
                    && annotated(graph, id, config.injectionAnnotations(), annotationMatchCache)) {
                written.add(id);
            }
            if (owner != null
                    && (annotated(graph, ownerId, config.keepAllMembersAnnotations(), annotationMatchCache)
                            || owner.kind() == NodeKind.ANNOTATION
                            || isSerializationMember(node)
                            || isRecordPlumbing(node, owner)
                            || (node.kind() == NodeKind.ENUM_CONSTANT && !config.reportEnumConstants())
                            || (config.beanConventions() && isBeanMember(node)))) {
                keep = true;
            }
            if (node.kind() == NodeKind.CONSTRUCTOR
                    && owner != null
                    && (annotated(graph, ownerId, config.instantiatedAnnotations(), annotationMatchCache)
                            || isResourceListed(owner, resourceClasses))) {
                keep = true;
            }
            if (node.modifiers().contains("static") && ownerId != null) {
                addEdge(refGraph, id, ownerId); // static access through a static import never names the owner
            }
            if (node.kind() == NodeKind.METHOD
                    && !node.modifiers().contains("static")
                    && !node.modifiers().contains("private")) {
                for (Edge e : graph.outgoing(id)) {
                    if (e.kind() != EdgeKind.OVERRIDES) continue;
                    needsOwner.add(id);
                    if (declaredMain.contains(e.toId())) {
                        addEdge(refGraph, e.toId(), id); // virtual dispatch
                    } else {
                        keep = true; // overrides library code, which may call it
                    }
                }
            }
            if (keep && ownerId != null)
                keptWithOwner.computeIfAbsent(ownerId, k -> new ArrayList<>()).add(id);
        }

        Set<String> reachable = new HashSet<>();
        Deque<String> queue = new ArrayDeque<>();
        Map<String, List<String>> pending = new HashMap<>();
        java.util.function.Consumer<String> reach = id -> {
            if (!declaredMain.contains(id) || reachable.contains(id)) return;
            Node node = graph.node(id);
            String ownerId = node.ownerId();
            if (needsOwner.contains(id) && (ownerId == null || !reachable.contains(ownerId))) {
                if (ownerId != null)
                    pending.computeIfAbsent(ownerId, k -> new ArrayList<>()).add(id);
                return;
            }
            reachable.add(id);
            queue.add(id);
        };
        roots.forEach(reach);
        while (!queue.isEmpty()) {
            String id = queue.poll();
            refGraph.getOrDefault(id, Set.of()).forEach(reach);
            Node node = graph.node(id);
            if (node != null && node.kind().isType()) {
                keptWithOwner.getOrDefault(id, List.of()).forEach(reach);
                List<String> waiting = pending.remove(id);
                if (waiting != null) waiting.forEach(reach);
            }
        }

        Set<String> unused = new LinkedHashSet<>(declaredMain);
        unused.removeAll(reachable);

        List<Reports.Finding> findings = new ArrayList<>();
        for (String id : unused) {
            Node node = graph.node(id);
            if (!isReportable(graph, node, unused, config)) continue;

            List<String> fromTests = List.copyOf(testReferences.getOrDefault(id, Set.of()));
            boolean byUnusedCode = referencedInMain.contains(id);
            Reports.Reason reason;
            String text;
            if (!fromTests.isEmpty()) {
                reason = Reports.Reason.ONLY_USED_FROM_TESTS;
                text = "is only used from tests (" + String.join(", ", fromTests) + ")"
                        + (byUnusedCode ? " and unused code" : "");
            } else if (byUnusedCode) {
                reason = Reports.Reason.ONLY_USED_BY_UNUSED_CODE;
                text = "is only used by unused code";
            } else if (written.contains(id)) {
                reason = Reports.Reason.ASSIGNED_NEVER_READ;
                text = "is assigned but never read";
            } else {
                reason = Reports.Reason.NEVER_USED;
                text = "is never used";
            }

            String kind = node.kind().label();
            String name = node.name();
            findings.add(new Reports.Finding(
                    node.file(),
                    node.position(),
                    node.line(),
                    node.column(),
                    kind,
                    name,
                    node.id(),
                    reason,
                    fromTests,
                    byUnusedCode,
                    kind + " " + name + " " + text));
        }
        findings.sort(Comparator.comparing((Reports.Finding f) -> f.file().toString())
                .thenComparingLong(Reports.Finding::position));
        return findings;
    }

    private static boolean isResourceListed(Node typeNode, Set<String> resourceClasses) {
        return resourceClasses.contains(typeNode.id())
                || (typeNode.binaryName() != null && resourceClasses.contains(typeNode.binaryName()));
    }

    private static boolean isReportable(Graph graph, Node node, Set<String> unused, LintConfig config) {
        if (!node.explicit() || node.file() == null) return false;
        if (node.kind() == NodeKind.CONSTRUCTOR
                && node.modifiers().contains("private")
                && node.paramTypes().isEmpty()) {
            return false; // the non-instantiable utility class idiom
        }
        String topLevelOrOwner = node.kind().isType() ? node.id() : node.ownerId();
        if (topLevelOrOwner != null && config.isExcluded(topLevelOrOwner)) return false;
        for (Node cur = node; cur != null; cur = cur.ownerId() != null ? graph.node(cur.ownerId()) : null) {
            if (cur.suppressed() || cur.generated()) return false;
            if (cur != node && cur.kind().isType() && unused.contains(cur.id())) return false; // outer type only
        }
        return true;
    }

    private static boolean isUsageEdge(EdgeKind kind) {
        return switch (kind) {
            case REFERENCES, CALLS, INSTANTIATES, READS, EXTENDS, IMPLEMENTS, ANNOTATED_WITH -> true;
            case WRITES, OVERRIDES -> false;
        };
    }

    private static void addEdge(Map<String, Set<String>> graph, String from, String to) {
        graph.computeIfAbsent(from, k -> new HashSet<>()).add(to);
    }

    private static boolean isMainMethod(Node node) {
        return node.kind() == NodeKind.METHOD
                && "main".equals(node.simpleName())
                && node.modifiers().contains("public")
                && node.modifiers().contains("static")
                && node.paramTypes().equals(List.of("java.lang.String[]"));
    }

    private static boolean isSerializationMember(Node node) {
        String name = node.simpleName();
        return switch (node.kind()) {
            case FIELD -> "serialVersionUID".equals(name) || "serialPersistentFields".equals(name);
            case METHOD ->
                Set.of("writeObject", "readObject", "readObjectNoData", "writeReplace", "readResolve")
                        .contains(name);
            default -> false;
        };
    }

    /** Record fields, accessors and canonical constructors are used by serializers and pattern matching. */
    private static boolean isRecordPlumbing(Node node, Node owner) {
        if (owner.kind() != NodeKind.RECORD) return false;
        List<String> components = owner.recordComponents();
        return switch (node.kind()) {
            case FIELD -> !node.modifiers().contains("static");
            case METHOD -> node.paramTypes().isEmpty() && components.contains(node.simpleName());
            case CONSTRUCTOR -> node.paramTypes().size() == components.size();
            default -> false;
        };
    }

    private static boolean isBeanMember(Node node) {
        if (!node.modifiers().contains("public") || node.modifiers().contains("static")) return false;
        if (node.kind() == NodeKind.CONSTRUCTOR) return node.paramTypes().isEmpty();
        if (node.kind() != NodeKind.METHOD) return false;
        String name = node.simpleName();
        int params = node.paramTypes().size();
        String ret = node.returnType();
        if (params == 0 && !"void".equals(ret) && hasPropertySuffix(name, "get")) return true;
        if (params == 0
                && hasPropertySuffix(name, "is")
                && ("boolean".equals(ret) || "java.lang.Boolean".equals(ret))) {
            return true;
        }
        return params == 1 && hasPropertySuffix(name, "set");
    }

    private static boolean hasPropertySuffix(String name, String prefix) {
        return name.length() > prefix.length()
                && name.startsWith(prefix)
                && Character.isUpperCase(name.charAt(prefix.length()));
    }

    /** True if {@code nodeId} carries an annotation in {@code names}, directly or via meta-annotations. */
    private static boolean annotated(
            Graph graph, String nodeId, Set<String> names, Map<String, Map<Set<String>, Boolean>> cache) {
        if (nodeId == null) return false;
        for (Edge e : graph.outgoing(nodeId)) {
            if (e.kind() == EdgeKind.ANNOTATED_WITH && matches(graph, e.toId(), names, new HashSet<>(), cache)) {
                return true;
            }
        }
        return false;
    }

    private static boolean matches(
            Graph graph,
            String annotationId,
            Set<String> names,
            Set<String> seen,
            Map<String, Map<Set<String>, Boolean>> cache) {
        Boolean cached = cache.getOrDefault(annotationId, Map.of()).get(names);
        if (cached != null) return cached;
        boolean result;
        if (names.contains(annotationId)) {
            result = true;
        } else if (!seen.add(annotationId) || annotationId.startsWith("java.lang.annotation.")) {
            return false; // cycle or JDK meta-annotation; don't cache partial answers from cycles
        } else {
            result = false;
            for (Edge meta : graph.outgoing(annotationId)) {
                if (meta.kind() == EdgeKind.ANNOTATED_WITH && matches(graph, meta.toId(), names, seen, cache)) {
                    result = true;
                    break;
                }
            }
        }
        cache.computeIfAbsent(annotationId, k -> new IdentityHashMap<>()).put(names, result);
        return result;
    }

    private static Set<String> resourceEntryClasses(List<Path> resourceDirs) {
        Set<String> classes = new HashSet<>();
        try {
            for (Path dir : resourceDirs) {
                Path services = dir.resolve("META-INF/services");
                if (Files.isDirectory(services)) {
                    try (Stream<Path> files = Files.list(services)) {
                        for (Path f : files.filter(Files::isRegularFile).toList()) readClassList(f, classes);
                    }
                }
                Path factories = dir.resolve("META-INF/spring.factories");
                if (Files.isRegularFile(factories)) {
                    Properties props = new Properties();
                    try (var reader = Files.newBufferedReader(factories)) {
                        props.load(reader);
                    }
                    for (String key : props.stringPropertyNames())
                        classes.addAll(LintConfig.list(props.getProperty(key)));
                }
                Path imports = dir.resolve("META-INF/spring");
                if (Files.isDirectory(imports)) {
                    try (Stream<Path> files = Files.list(imports)) {
                        for (Path f : files.filter(p -> p.toString().endsWith(".imports"))
                                .toList()) {
                            readClassList(f, classes);
                        }
                    }
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return classes;
    }

    private static void readClassList(Path file, Set<String> into) throws IOException {
        for (String line : Files.readAllLines(file)) {
            int hash = line.indexOf('#');
            String name = (hash >= 0 ? line.substring(0, hash) : line).trim();
            if (!name.isEmpty()) into.add(name);
        }
    }
}
