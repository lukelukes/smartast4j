package smartast4j.linter;

import smartast4j.core.Json;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Writes findings as text ({@code path:line:col: message}), JSON and SARIF 2.1.0. */
public final class Reports {
    public enum Reason {
        NEVER_USED("never-used", "Declaration is never used", "Nothing in main code references this declaration."),
        ONLY_USED_BY_UNUSED_CODE(
                "only-used-by-unused-code",
                "Declaration is only used by unused code",
                "Only other unused declarations reference this one; removing them makes it unused too."),
        ASSIGNED_NEVER_READ(
                "assigned-never-read",
                "Field is assigned but never read",
                "The field is written but its value is never read."),
        ONLY_USED_FROM_TESTS(
                "only-used-from-tests",
                "Declaration is only used from tests",
                "Only test source sets reference this declaration; production code never does.");

        public final String id;
        public final String title;
        public final String description;

        Reason(String id, String title, String description) {
            this.id = id;
            this.title = title;
            this.description = description;
        }
    }

    /**
     * @param kind                 class, interface, enum, record, annotation, method, constructor, field, enum constant
     * @param name                 display name, e.g. {@code GreetingService.greet(String)}
     * @param qualifiedName        stable id, e.g. {@code demo.GreetingService#greet(java.lang.String)}
     * @param testSourceSets       test source sets referencing it, for {@link Reason#ONLY_USED_FROM_TESTS}
     * @param alsoUsedByUnusedCode whether unused main code references it as well
     */
    public record Finding(
            Path file,
            long position,
            int line,
            int column,
            String kind,
            String name,
            String qualifiedName,
            Reason reason,
            List<String> testSourceSets,
            boolean alsoUsedByUnusedCode,
            String message) {}

    private Reports() {}

    public static String text(List<Finding> findings) {
        StringBuilder sb = new StringBuilder();
        for (Finding f : findings) {
            sb.append(f.file())
                    .append(':')
                    .append(f.line())
                    .append(':')
                    .append(f.column())
                    .append(": ")
                    .append(f.message())
                    .append('\n');
        }
        return sb.toString();
    }

    public static String json(List<Finding> findings, Path baseDir) {
        List<Object> items = new ArrayList<>();
        for (Finding f : findings) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("file", f.file().toString());
            item.put("path", relative(f.file(), baseDir));
            item.put("line", f.line());
            item.put("column", f.column());
            item.put("kind", f.kind());
            item.put("name", f.name());
            item.put("qualifiedName", f.qualifiedName());
            item.put("reason", f.reason().id);
            item.put("testSourceSets", f.testSourceSets());
            item.put("alsoUsedByUnusedCode", f.alsoUsedByUnusedCode());
            item.put("message", f.message());
            items.add(item);
        }
        Map<String, Object> root = new LinkedHashMap<>();
        root.put("tool", "smartast4j");
        root.put("toolVersion", version());
        root.put("schemaVersion", 1);
        root.put("findings", items);
        return Json.write(root) + "\n";
    }

    public static String sarif(List<Finding> findings, Path baseDir) {
        List<Object> rules = new ArrayList<>();
        for (Reason r : Reason.values()) {
            rules.add(map(
                    "id", r.id,
                    "name", camel(r.id),
                    "shortDescription", map("text", r.title),
                    "fullDescription", map("text", r.description),
                    "defaultConfiguration", map("level", "warning")));
        }
        List<Object> results = new ArrayList<>();
        for (Finding f : findings) {
            String path = relative(f.file(), baseDir);
            Map<String, Object> artifact = path.equals(f.file().toString())
                    ? map("uri", f.file().toUri().toString())
                    : map("uri", path, "uriBaseId", "SRCROOT");
            results.add(map(
                    "ruleId", f.reason().id,
                    "ruleIndex", f.reason().ordinal(),
                    "level", "warning",
                    "message", map("text", f.message()),
                    "locations",
                            List.of(map(
                                    "physicalLocation",
                                            map(
                                                    "artifactLocation",
                                                    artifact,
                                                    "region",
                                                    map("startLine", f.line(), "startColumn", f.column())),
                                    "logicalLocations",
                                            List.of(map(
                                                    "fullyQualifiedName", f.qualifiedName(),
                                                    "kind", logicalKind(f.kind()))))),
                    // Keyed on the declaration, so moving code around doesn't open a "new" alert.
                    "partialFingerprints", map("smartast4jDeclaration/v1", f.qualifiedName() + "|" + f.reason().id),
                    "properties",
                            map(
                                    "kind", f.kind(),
                                    "testSourceSets", f.testSourceSets(),
                                    "alsoUsedByUnusedCode", f.alsoUsedByUnusedCode())));
        }
        Map<String, Object> run = new LinkedHashMap<>();
        run.put("tool", map("driver", map("name", "smartast4j", "version", version(), "rules", rules)));
        if (baseDir != null) {
            String uri = baseDir.toUri().toString();
            run.put("originalUriBaseIds", map("SRCROOT", map("uri", uri.endsWith("/") ? uri : uri + "/")));
        }
        run.put("results", results);
        return Json.write(map(
                        "$schema", "https://json.schemastore.org/sarif-2.1.0.json",
                        "version", "2.1.0",
                        "runs", List.of(run)))
                + "\n";
    }

    public static void write(Path file, String content) {
        if (file == null) return;
        try {
            Path parent = file.toAbsolutePath().getParent();
            if (parent != null) Files.createDirectories(parent);
            Files.writeString(file, content);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Forward-slash path relative to {@code baseDir} if the file is under it, else the absolute path. */
    public static String relative(Path file, Path baseDir) {
        if (baseDir == null || !file.startsWith(baseDir)) return file.toString();
        return baseDir.relativize(file).toString().replace('\\', '/');
    }

    private static String logicalKind(String kind) {
        return switch (kind) {
            case "method", "constructor" -> "function";
            case "field", "enum constant" -> "member";
            default -> "type";
        };
    }

    private static String camel(String id) {
        StringBuilder sb = new StringBuilder();
        boolean upper = true;
        for (char c : id.toCharArray()) {
            if (c == '-') {
                upper = true;
            } else {
                sb.append(upper ? Character.toUpperCase(c) : c);
                upper = false;
            }
        }
        return sb.toString();
    }

    private static String version() {
        String v = Reports.class.getPackage().getImplementationVersion();
        return v != null ? v : "dev";
    }

    private static Map<String, Object> map(Object... keyValues) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (int i = 0; i < keyValues.length; i += 2) m.put((String) keyValues[i], keyValues[i + 1]);
        return m;
    }
}
