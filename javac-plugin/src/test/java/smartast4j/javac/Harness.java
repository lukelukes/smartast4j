package smartast4j.javac;

import com.sun.source.util.JavacTask;

import javax.tools.Diagnostic;
import javax.tools.DiagnosticCollector;
import javax.tools.JavaCompiler;
import javax.tools.JavaFileObject;
import javax.tools.SimpleJavaFileObject;
import javax.tools.StandardJavaFileManager;
import javax.tools.ToolProvider;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Compiles sources in-process with the analyzer attached and returns its findings. */
final class Harness {
    /** Stand-ins for framework annotations; the analyzer matches by qualified name, so these behave like the real ones. */
    private static final Map<String, String> STUBS = Map.ofEntries(
            Map.entry("org.springframework.stereotype.Component", "public @interface Component {}"),
            Map.entry("org.springframework.stereotype.Service", "@Component public @interface Service {}"),
            Map.entry("org.springframework.stereotype.Controller", "@Component public @interface Controller {}"),
            Map.entry(
                    "org.springframework.web.bind.annotation.RestController",
                    "@org.springframework.stereotype.Controller public @interface RestController {}"),
            Map.entry(
                    "org.springframework.web.bind.annotation.RequestMapping",
                    "public @interface RequestMapping { String[] value() default {}; }"),
            Map.entry(
                    "org.springframework.web.bind.annotation.GetMapping",
                    "@RequestMapping public @interface GetMapping { String[] value() default {}; }"),
            Map.entry(
                    "org.springframework.context.annotation.Configuration",
                    "@org.springframework.stereotype.Component public @interface Configuration {}"),
            Map.entry("org.springframework.context.annotation.Bean", "public @interface Bean {}"),
            Map.entry(
                    "org.springframework.scheduling.annotation.Scheduled",
                    "public @interface Scheduled { String cron() default \"\"; }"),
            Map.entry("org.springframework.context.event.EventListener", "public @interface EventListener {}"),
            Map.entry("org.springframework.beans.factory.annotation.Autowired", "public @interface Autowired {}"),
            Map.entry("jakarta.persistence.Entity", "public @interface Entity {}"),
            Map.entry("com.fasterxml.jackson.annotation.JacksonAnnotation", "public @interface JacksonAnnotation {}"),
            Map.entry(
                    "com.fasterxml.jackson.annotation.JsonCreator",
                    "@JacksonAnnotation public @interface JsonCreator {}"));

    private static Path stubClasses;

    private Harness() {}

    static Set<String> findings(Map<String, String> sources, String... options) {
        return run(sources, options).findings;
    }

    record Result(Set<String> findings, List<String> errors) {}

    static Result run(Map<String, String> sources, String... options) {
        return runInternal(sources, null, List.of(), true, options);
    }

    /** Compiles sources emitting class files into {@code classesOut} so downstream modules can compile against them. */
    static Result runWithClassesOut(
            Map<String, String> sources, Path classesOut, List<Path> extraClasspath, String... options) {
        return runInternal(sources, classesOut, extraClasspath, false, options);
    }

    private static Result runInternal(
            Map<String, String> sources,
            Path classesOut,
            List<Path> extraClasspath,
            boolean stopAtFlow,
            String... options) {
        JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
        DiagnosticCollector<JavaFileObject> diagnostics = new DiagnosticCollector<>();
        try (StandardJavaFileManager fm = compiler.getStandardFileManager(diagnostics, Locale.ROOT, null)) {
            Path out = classesOut != null
                    ? Files.createDirectories(classesOut)
                    : Files.createTempDirectory("smartast4j-out");
            StringBuilder cp = new StringBuilder(stubs().toString());
            for (Path entry : extraClasspath) {
                cp.append(java.io.File.pathSeparator).append(entry);
            }
            List<String> args =
                    new ArrayList<>(List.of("-d", out.toString(), "-classpath", cp.toString(), "-proc:none"));
            if (stopAtFlow) args.add("-XDshould-stop.ifNoError=FLOW");
            JavacTask task = (JavacTask) compiler.getTask(null, fm, diagnostics, args, null, toFiles(sources));
            new SmartAst4jJavacPlugin().init(task, options);
            task.call();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        Set<String> findings = new TreeSet<>();
        List<String> errors = new ArrayList<>();
        for (Diagnostic<? extends JavaFileObject> d : diagnostics.getDiagnostics()) {
            String msg = d.getMessage(Locale.ROOT);
            if (msg.startsWith(Analyzer.TAG)) findings.add(msg.substring(Analyzer.TAG.length()));
            else if (d.getKind() == Diagnostic.Kind.ERROR) errors.add(d.toString());
        }
        if (!errors.isEmpty() && findings.size() > 0) {
            throw new AssertionError("findings reported despite compile errors: " + errors);
        }
        return new Result(findings, errors);
    }

    private static synchronized Path stubs() throws IOException {
        if (stubClasses != null) return stubClasses;
        Map<String, String> sources = new java.util.HashMap<>();
        STUBS.forEach((fqn, body) -> {
            String pkg = fqn.substring(0, fqn.lastIndexOf('.'));
            sources.put(fqn, "package " + pkg + ";\n" + body);
        });
        Path out = Files.createTempDirectory("smartast4j-stubs");
        JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
        boolean ok = compiler.getTask(null, null, null, List.of("-d", out.toString()), null, toFiles(sources))
                .call();
        if (!ok) throw new IllegalStateException("stubs failed to compile");
        stubClasses = out;
        return out;
    }

    private static final Pattern TYPE_NAME = Pattern.compile("(?:class|interface|enum|record|@interface)\\s+(\\w+)");
    private static final Pattern PACKAGE = Pattern.compile("^\\s*package\\s+([\\w.]+)\\s*;", Pattern.MULTILINE);

    /** Keys are qualified names; a key of just a package-less name works too. */
    private static List<JavaFileObject> toFiles(Map<String, String> sources) {
        List<JavaFileObject> files = new ArrayList<>();
        sources.forEach((name, code) -> {
            // "root/pkg.Name" puts the file under /src/root/, e.g. a test source set root.
            int slash = name.lastIndexOf('/');
            String path =
                    name.substring(0, slash + 1) + name.substring(slash + 1).replace('.', '/') + ".java";
            files.add(new SimpleJavaFileObject(URI.create("mem:///src/" + path), JavaFileObject.Kind.SOURCE) {
                @Override
                public CharSequence getCharContent(boolean ignoreEncodingErrors) {
                    return code;
                }
            });
        });
        return files;
    }

    /** Like {@link #sources} but placed under {@code /src/<root>/}, for use as test source set roots. */
    static Map<String, String> sourcesUnder(String root, String... codes) {
        Map<String, String> map = new java.util.LinkedHashMap<>();
        sources(codes).forEach((k, v) -> map.put(root + "/" + k, v));
        return map;
    }

    /** Builds a source map, deriving each key from the source's package and first type declaration. */
    static Map<String, String> sources(String... codes) {
        Map<String, String> map = new java.util.LinkedHashMap<>();
        for (String code : codes) {
            Matcher type = TYPE_NAME.matcher(code);
            if (!type.find()) throw new IllegalArgumentException("no type in: " + code);
            Matcher pkg = PACKAGE.matcher(code);
            String prefix = pkg.find() ? pkg.group(1) + "." : "";
            map.put(prefix + type.group(1), code);
        }
        return map;
    }
}
