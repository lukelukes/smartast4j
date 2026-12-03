package smartast4j.javac;

import smartast4j.linter.LintConfig;

import java.io.File;
import java.io.IOException;
import java.io.Reader;
import java.io.UncheckedIOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.TreeMap;
import java.util.regex.Pattern;

/**
 * Javac plugin options; lint-specific rules live in {@link LintConfig}.
 *
 * <ul>
 *   <li>{@code entryPointAnnotations}, {@code keepAllMembersAnnotations}, {@code instantiatedAnnotations},
 *       {@code excludeClasses}, {@code beanConventions}, {@code reportEnumConstants}, {@code resourceDirs}: forwarded
 *       to {@link LintConfig}.
 *   <li>{@code generatedDir}: sources under this dir (annotation processor output) count as users but are not
 *       reported.
 *   <li>{@code report}, {@code jsonReport}, {@code sarifReport}: output report paths.
 *   <li>{@code reportBaseDir}: paths in JSON and SARIF reports are made relative to this (usually the repo root).
 *   <li>{@code graphOut}: optional output path for the serialized {@code graph.jsonl} semantic graph.
 *   <li>{@code module}: optional owning module name (e.g. {@code :core}) stamped onto declared graph nodes.
 *   <li>{@code lint}: whether to run dead-code analysis and emit warnings/reports (default {@code true}).
 *   <li>{@code testSourceSet.<name>}: path-separated source roots of a test source set.
 * </ul>
 */
final class Config {
    final LintConfig lint = new LintConfig();
    final Map<String, List<Path>> testSourceRoots = new TreeMap<>();
    Path generatedDir;
    Path report;
    Path jsonReport;
    Path sarifReport;
    Path reportBaseDir;
    Path graphOut;
    String module;
    boolean lintEnabled = true;

    static Config parse(String... args) {
        Config config = new Config();
        for (String arg : args) {
            int eq = arg.indexOf('=');
            if (eq < 0) {
                throw new IllegalArgumentException("SmartAst4j: expected key=value, got '" + arg + "'");
            }
            String key = arg.substring(0, eq);
            String value = arg.substring(eq + 1);
            if (key.equals("config")) {
                config.load(Path.of(URI.create(value)));
            } else {
                config.set(key, value);
            }
        }
        return config;
    }

    private void load(Path file) {
        Properties props = new Properties();
        try (Reader reader = Files.newBufferedReader(file)) {
            props.load(reader);
        } catch (IOException e) {
            throw new UncheckedIOException("SmartAst4j: cannot read config " + file, e);
        }
        for (String key : props.stringPropertyNames()) {
            set(key, props.getProperty(key));
        }
    }

    private void set(String key, String value) {
        if (key.startsWith("testSourceSet.")) {
            List<Path> roots =
                    testSourceRoots.computeIfAbsent(key.substring("testSourceSet.".length()), k -> new ArrayList<>());
            for (String dir : value.split(Pattern.quote(File.pathSeparator))) {
                if (!dir.isBlank()) roots.add(Path.of(dir).toAbsolutePath().normalize());
            }
            return;
        }
        switch (key) {
            case "entryPointAnnotations" -> lint.entryPointAnnotations().addAll(LintConfig.list(value));
            case "keepAllMembersAnnotations" -> lint.keepAllMembersAnnotations().addAll(LintConfig.list(value));
            case "instantiatedAnnotations" -> lint.instantiatedAnnotations().addAll(LintConfig.list(value));
            case "excludeClasses" -> LintConfig.list(value).forEach(lint::addExcludeGlob);
            case "beanConventions" -> lint.setBeanConventions(Boolean.parseBoolean(value));
            case "reportEnumConstants" -> lint.setReportEnumConstants(Boolean.parseBoolean(value));
            case "resourceDirs" -> {
                for (String dir : value.split(Pattern.quote(File.pathSeparator))) {
                    if (!dir.isBlank()) lint.resourceDirs().add(Path.of(dir));
                }
            }
            case "generatedDir" ->
                generatedDir =
                        value.isBlank() ? null : Path.of(value).toAbsolutePath().normalize();
            case "report" -> report = value.isBlank() ? null : Path.of(value);
            case "jsonReport" -> jsonReport = value.isBlank() ? null : Path.of(value);
            case "sarifReport" -> sarifReport = value.isBlank() ? null : Path.of(value);
            case "reportBaseDir" ->
                reportBaseDir =
                        value.isBlank() ? null : Path.of(value).toAbsolutePath().normalize();
            case "graphOut" -> graphOut = value.isBlank() ? null : Path.of(value);
            case "module" -> module = value.isBlank() ? null : value;
            case "lint" -> lintEnabled = Boolean.parseBoolean(value);
            default -> throw new IllegalArgumentException("SmartAst4j: unknown option '" + key + "'");
        }
    }

    /** The test source set {@code file} belongs to, or null for main code. */
    String testSourceSetOf(Path file) {
        for (Map.Entry<String, List<Path>> e : testSourceRoots.entrySet()) {
            for (Path root : e.getValue()) {
                if (file.startsWith(root)) return e.getKey();
            }
        }
        return null;
    }
}
