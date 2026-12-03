package smartast4j.cli;

import smartast4j.core.Graph;
import smartast4j.core.JsonlCodec;
import smartast4j.core.Node;

import java.io.IOException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;

/**
 * Fast filesystem scanner for cached {@code build/smartast4j/graph.jsonl} index files and mtime staleness across
 * {@code src/**\/*.java}, {@code build.gradle*}, {@code settings.gradle*}, and {@code gradle/libs.versions.toml}.
 */
public final class IndexScanner {
    private static final Set<String> SKIPPED_DIRS =
            Set.of(".git", ".gradle", ".worktrees", ".idea", ".vscode", "node_modules", "target", "out");
    private static final int MAX_MODIFIED_SAMPLE = 5;

    private IndexScanner() {}

    /** Scans {@code projectDir} for index files and staleness; optionally reads graph files for node/edge counts. */
    public static IndexStatus scan(Path projectDir, boolean loadGraphs) {
        Path root = projectDir.toAbsolutePath().normalize();
        if (!Files.isDirectory(root)) {
            throw CliException.runtime(
                    "project directory does not exist: " + root, "pass a valid project directory with -p <DIR>", null);
        }

        List<Path> graphFiles = new ArrayList<>();
        List<FileMtime> watchedInputs = new ArrayList<>();

        try {
            Files.walkFileTree(root, new SimpleFileVisitor<>() {
                @Override
                public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) {
                    if (dir.equals(root)) return FileVisitResult.CONTINUE;
                    String name = dir.getFileName().toString();
                    if (SKIPPED_DIRS.contains(name)) {
                        return FileVisitResult.SKIP_SUBTREE;
                    }
                    if ("build".equals(name)) {
                        Path graph = dir.resolve("smartast4j").resolve("graph.jsonl");
                        if (Files.isRegularFile(graph)) {
                            graphFiles.add(graph);
                        }
                        return FileVisitResult.SKIP_SUBTREE;
                    }
                    return FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) {
                    if (isWatchedInput(root, file)) {
                        watchedInputs.add(
                                new FileMtime(file, attrs.lastModifiedTime().toInstant()));
                    }
                    return FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult visitFileFailed(Path file, IOException exc) {
                    return FileVisitResult.CONTINUE;
                }
            });
        } catch (IOException e) {
            throw CliException.runtime("failed to scan project directory " + root, null, e);
        }

        graphFiles.sort(Comparator.naturalOrder());

        if (graphFiles.isEmpty()) {
            return new IndexStatus(root, IndexStatus.Freshness.MISSING, List.of(), null, null, 0, List.of());
        }

        List<IndexStatus.ModuleIndex> modules = new ArrayList<>();
        Instant oldest = null;
        Instant newest = null;
        for (Path graphFile : graphFiles) {
            Instant mtime = lastModified(graphFile);
            if (oldest == null || mtime.isBefore(oldest)) oldest = mtime;
            if (newest == null || mtime.isAfter(newest)) newest = mtime;

            Path relative = root.relativize(graphFile);
            String moduleName = inferModuleName(root, graphFile);
            int totalNodes = 0;
            int declaredNodes = 0;
            int edgeCount = 0;

            if (loadGraphs) {
                Graph graph = readGraphOrThrow(graphFile);
                totalNodes = graph.nodes().size();
                edgeCount = graph.edges().size();
                String detectedModule = null;
                for (Node node : graph.nodes()) {
                    if (!node.external()) {
                        declaredNodes++;
                        if (detectedModule == null
                                && node.module() != null
                                && !node.module().isBlank()) {
                            detectedModule = node.module();
                        }
                    }
                }
                if (detectedModule != null) {
                    moduleName = detectedModule;
                }
            }

            modules.add(new IndexStatus.ModuleIndex(
                    moduleName, graphFile, relative, totalNodes, declaredNodes, edgeCount, mtime));
        }

        modules.sort(Comparator.comparing(IndexStatus.ModuleIndex::module));

        int modifiedCount = 0;
        List<Path> modifiedSample = new ArrayList<>();
        for (FileMtime input : watchedInputs) {
            if (input.mtime().isAfter(oldest)) {
                modifiedCount++;
                if (modifiedSample.size() < MAX_MODIFIED_SAMPLE) {
                    modifiedSample.add(root.relativize(input.path()));
                }
            }
        }

        IndexStatus.Freshness freshness = modifiedCount > 0 ? IndexStatus.Freshness.STALE : IndexStatus.Freshness.FRESH;
        return new IndexStatus(root, freshness, modules, oldest, newest, modifiedCount, modifiedSample);
    }

    /** Finds cached index files and intermediate index directories under {@code projectDir} for {@code clean index}. */
    public static List<Path> findCleanTargets(Path projectDir) {
        Path root = projectDir.toAbsolutePath().normalize();
        if (!Files.isDirectory(root)) {
            throw CliException.runtime(
                    "project directory does not exist: " + root, "pass a valid project directory with -p <DIR>", null);
        }

        List<Path> targets = new ArrayList<>();
        try {
            Files.walkFileTree(root, new SimpleFileVisitor<>() {
                @Override
                public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) {
                    if (dir.equals(root)) return FileVisitResult.CONTINUE;
                    String name = dir.getFileName().toString();
                    if (SKIPPED_DIRS.contains(name)) {
                        return FileVisitResult.SKIP_SUBTREE;
                    }
                    if ("build".equals(name)) {
                        Path smartastDir = dir.resolve("smartast4j");
                        Path graphFile = smartastDir.resolve("graph.jsonl");
                        Path indexDir = smartastDir.resolve("index");
                        if (Files.exists(graphFile)) targets.add(graphFile);
                        if (Files.exists(indexDir)) targets.add(indexDir);
                        return FileVisitResult.SKIP_SUBTREE;
                    }
                    return FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult visitFileFailed(Path file, IOException exc) {
                    return FileVisitResult.CONTINUE;
                }
            });
        } catch (IOException e) {
            throw CliException.runtime("failed to scan index files under " + root, null, e);
        }

        targets.sort(Comparator.naturalOrder());
        return targets;
    }

    static boolean isWatchedInput(Path root, Path file) {
        String fileName = file.getFileName().toString();
        if (fileName.startsWith("build.gradle") || fileName.startsWith("settings.gradle")) {
            return true;
        }
        Path rel = root.relativize(file);
        if (rel.getNameCount() == 2
                && "gradle".equals(rel.getName(0).toString())
                && "libs.versions.toml".equals(rel.getName(1).toString())) {
            return true;
        }
        if (fileName.endsWith(".java")) {
            for (int i = 0; i < rel.getNameCount() - 1; i++) {
                if ("src".equals(rel.getName(i).toString())) {
                    return true;
                }
            }
        }
        return false;
    }

    static String inferModuleName(Path root, Path graphFile) {
        // graphFile is <moduleDir>/build/smartast4j/graph.jsonl
        Path smartastDir = graphFile.getParent();
        Path buildDir = smartastDir != null ? smartastDir.getParent() : null;
        Path moduleDir = buildDir != null ? buildDir.getParent() : null;
        if (moduleDir == null || moduleDir.equals(root)) {
            return ":";
        }
        Path rel = root.relativize(moduleDir);
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < rel.getNameCount(); i++) {
            sb.append(':').append(rel.getName(i));
        }
        return sb.toString();
    }

    private static Instant lastModified(Path file) {
        try {
            return Files.getLastModifiedTime(file).toInstant();
        } catch (IOException e) {
            throw CliException.runtime("failed to read timestamp of " + file, null, e);
        }
    }

    private static Graph readGraphOrThrow(Path graphFile) {
        try {
            return JsonlCodec.read(graphFile);
        } catch (RuntimeException e) {
            throw CliException.runtime(
                    "unreadable graph index " + graphFile + ": " + e.getMessage(), "smartast4j build index --force", e);
        }
    }

    private record FileMtime(Path path, Instant mtime) {}
}
