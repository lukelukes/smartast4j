package smartast4j.javac;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static smartast4j.javac.Harness.findings;
import static smartast4j.javac.Harness.sources;
import static smartast4j.javac.Harness.sourcesUnder;

class AnalyzerTest {

    /** Each case: sources, the exact set of expected findings. Anything extra is a false positive. */
    static Stream<Arguments> cases() {
        return Stream.of(
                Arguments.of(
                        "unused and recursive-only methods",
                        sources("""
                        package a;
                        public class App {
                            public static void main(String[] args) { used(); }
                            static void used() { }
                            public void neverCalled() { }
                            private int countdown(int n) { return n == 0 ? 0 : countdown(n - 1); }
                        }
                        """),
                        Set.of("method App.neverCalled() is never used", "method App.countdown(int) is never used")),
                Arguments.of(
                        "dead chains are reported transitively",
                        sources("""
                        package a;
                        public class App {
                            public static void main(String[] args) { }
                            void a() { b(); }
                            void b() { c(); }
                            void c() { b(); }
                        }
                        """),
                        Set.of(
                                "method App.a() is never used",
                                "method App.b() is only used by unused code",
                                "method App.c() is only used by unused code")),
                Arguments.of(
                        "fields: read vs write-only vs constants in annotations and switches",
                        sources("""
                        package a;
                        public class App {
                            static final String PATH = "/x";
                            static final int ONE = 1;
                            static final int UNUSED_CONSTANT = 2;
                            private int read;
                            private int writeOnly;
                            private int incremented;
                            @Deprecated(since = PATH)
                            public static void main(String[] args) {
                                App app = new App();
                                app.writeOnly = 3;
                                app.incremented++;
                                switch (args.length) { case ONE -> System.out.println(app.read); default -> { } }
                            }
                        }
                        """),
                        Set.of(
                                "field App.UNUSED_CONSTANT is never used",
                                "field App.writeOnly is assigned but never read",
                                "field App.incremented is assigned but never read")),
                Arguments.of(
                        "spring entry points, meta-annotations, injection",
                        sources("""
                        package a;
                        import org.springframework.web.bind.annotation.*;
                        @RestController
                        public class Controller {
                            private final Service service;
                            Controller(Service service) { this.service = service; }
                            @GetMapping("/x") public String get() { return service.used(); }
                        }
                        """, """
                        package a;
                        @org.springframework.stereotype.Service
                        public class Service {
                            @org.springframework.beans.factory.annotation.Autowired Helper injectedButUnread;
                            public String used() { return "x"; }
                            public String unused() { return "y"; }
                            @org.springframework.scheduling.annotation.Scheduled(cron = "* * * * * *") void tick() { }
                            @org.springframework.context.event.EventListener void on(Object event) { }
                        }
                        """, """
                        package a;
                        @org.springframework.context.annotation.Configuration
                        public class Config {
                            @org.springframework.context.annotation.Bean Helper helper() { return new Helper(); }
                            Helper notABean() { return null; }
                        }
                        """, """
                        package a;
                        public class Helper { }
                        """, """
                        package a;
                        public class NotABean { void x() { } }
                        """),
                        Set.of(
                                "field Service.injectedButUnread is assigned but never read",
                                "method Service.unused() is never used",
                                "method Config.notABean() is never used",
                                "class a.NotABean is never used")),
                Arguments.of(
                        "interface dispatch and library overrides",
                        sources("""
                        package a;
                        public class App {
                            public static void main(String[] args) {
                                Shape s = new Circle();
                                s.area();
                            }
                        }
                        """, """
                        package a;
                        interface Shape { double area(); void unusedOp(); }
                        """, """
                        package a;
                        class Circle implements Shape {
                            public double area() { return helper(); }
                            public void unusedOp() { }
                            private double helper() { return 1; }
                            @Override public String toString() { return "circle"; }
                        }
                        """, """
                        package a;
                        class NeverInstantiated implements Shape, Runnable {
                            public double area() { return 0; }
                            public void unusedOp() { }
                            public void run() { }
                        }
                        """),
                        Set.of(
                                "method Shape.unusedOp() is never used",
                                "method Circle.unusedOp() is never used",
                                "class a.NeverInstantiated is never used")),
                Arguments.of("lambdas, method refs, anonymous classes, static imports", sources("""
                        package a;
                        import static a.Util.helper;
                        public class App {
                            public static void main(String[] args) {
                                java.util.List.of("x").forEach(App::print);
                                Runnable r = new Runnable() { public void run() { helper(); } };
                                java.util.function.Supplier<String> s = () -> fromLambda();
                            }
                            static void print(String s) { }
                            static String fromLambda() { return ""; }
                        }
                        """, """
                        package a;
                        public final class Util {
                            private Util() { }
                            public static void helper() { }
                        }
                        """), Set.of()),
                Arguments.of(
                        "nested types report the outermost unused type only",
                        sources("""
                        package a;
                        public class App {
                            public static void main(String[] args) { new Used(); }
                            static class Used { }
                            static class Unused { void m() { } static class Deeper { } }
                        }
                        """),
                        Set.of("class a.App.Unused is never used")),
                Arguments.of(
                        "suppression, bean conventions, enums, records, serialization, entities",
                        sources("""
                        package a;
                        public class App {
                            public static void main(String[] args) {
                                new Dto(); new Point(1, 2); Color.RED.name(); new Ser(); new Person();
                            }
                            @SuppressWarnings("unused") void suppressed() { }
                        }
                        """, """
                        package a;
                        public class Dto {
                            private String name;
                            public String getName() { return name; }
                            public void setName(String name) { this.name = name; }
                            public boolean isActive() { return true; }
                            public String compute() { return ""; }
                        }
                        """, """
                        package a;
                        public record Point(int x, int y) { public int x() { return x; } }
                        """, """
                        package a;
                        public enum Color { RED, GREEN }
                        """, """
                        package a;
                        public class Ser implements java.io.Serializable {
                            private static final long serialVersionUID = 1L;
                            private Object readResolve() { return this; }
                        }
                        """, """
                        package a;
                        @jakarta.persistence.Entity
                        public class Person { private Long id; protected Person(String s) { } public Person() { } }
                        """),
                        Set.of("method Dto.compute() is never used")),
                Arguments.of("jackson creators via meta-annotation", sources("""
                        package a;
                        public class App {
                            public static void main(String[] args) { Object o = Payload.class; }
                        }
                        """, """
                        package a;
                        public class Payload {
                            @com.fasterxml.jackson.annotation.JsonCreator
                            static Payload of(String s) { return new Payload(); }
                        }
                        """), Set.of()));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("cases")
    void reportsExactlyTheUnusedDeclarations(String name, Map<String, String> sources, Set<String> expected) {
        assertEquals(new TreeSet<>(expected), findings(sources));
    }

    @Test
    void beanConventionsCanBeTurnedOff() {
        var src = sources("""
                package a;
                public class App {
                    private String name;
                    public static void main(String[] args) { new App(); }
                    public String getName() { return name; }
                }
                """);
        assertEquals(Set.of(), findings(src));
        assertEquals(
                Set.of("method App.getName() is never used", "field App.name is only used by unused code"),
                findings(src, "beanConventions=false"));
    }

    @Test
    void enumConstantsCanBeReported() {
        var src = sources("""
                package a;
                public class App { public static void main(String[] args) { Color.RED.name(); } }
                """, """
                package a;
                public enum Color { RED, GREEN }
                """);
        assertEquals(Set.of("enum constant Color.GREEN is never used"), findings(src, "reportEnumConstants=true"));
    }

    @Test
    void customEntryPointsAndExcludes() {
        var src = sources("""
                package a;
                public class App {
                    public static void main(String[] args) { }
                    @Hook void hooked() { }
                }
                """, """
                package a;
                public @interface Hook { }
                """, """
                package a.gen;
                public class Generated1 { }
                """);
        assertEquals(
                Set.of(
                        "method App.hooked() is never used",
                        "annotation a.Hook is only used by unused code",
                        "class a.gen.Generated1 is never used"),
                findings(src));
        assertEquals(Set.of(), findings(src, "entryPointAnnotations=a.Hook", "excludeClasses=a.gen.**"));
    }

    @Test
    void classesListedInServiceFilesAreEntryPoints(@TempDir Path resources) throws Exception {
        Files.createDirectories(resources.resolve("META-INF/services"));
        Files.writeString(resources.resolve("META-INF/services/java.lang.Runnable"), "# comment\na.Task\n");
        Files.createDirectories(resources.resolve("META-INF/spring"));
        Files.writeString(
                resources.resolve("META-INF/spring/org.springframework.boot.autoconfigure.AutoConfiguration.imports"),
                "a.AutoConfig\n");
        var src = sources("""
                package a;
                public class Task implements Runnable { public Task() { } public void run() { } }
                """, """
                package a;
                public class AutoConfig { AutoConfig() { } }
                """);
        assertEquals(Set.of(), findings(src, "resourceDirs=" + resources));
    }

    @Test
    void writesReportWithPositionsOfTheName(@TempDir Path dir) throws Exception {
        Path report = dir.resolve("out/report.txt");
        findings(sources("""
                package a;
                public class App {
                    public static void main(String[] args) { }
                    @Deprecated
                    void unused() { }
                }
                """), "report=" + report);
        assertEquals(List.of("/src/a/App.java:5:10: method App.unused() is never used"), Files.readAllLines(report));
    }

    @Test
    void namesTheTestSourceSetsThatAreTheOnlyUsers() {
        var src = new java.util.LinkedHashMap<>(sources("""
                package a;
                public class App {
                    public static void main(String[] args) { new App().used(); }
                    void used() { }
                    void unitOnly() { }
                    void bothSuites() { }
                    void testOnlyAndDeadCode() { }
                    void dead() { testOnlyAndDeadCode(); }
                    void calledByTestOnly() { }
                    void callsHelper() { calledByTestOnly(); }
                    void reallyUnused() { }
                }
                """, """
                package a;
                class TestFixture { }
                """));
        src.putAll(sourcesUnder("test", """
                package a;
                class AppTest {
                    void t() { App app = new App(); app.unitOnly(); app.bothSuites(); app.testOnlyAndDeadCode();
                               app.callsHelper(); app.used(); }
                    void unusedTestHelper() { }
                }
                """));
        src.putAll(sourcesUnder("integrationTest", """
                package a;
                class AppIT { void t() { new App().bothSuites(); } }
                """));
        String test = "testSourceSet.test=/src/test";
        String it = "testSourceSet.integrationTest=/src/integrationTest";

        assertEquals(
                Set.of(
                        "method App.unitOnly() is only used from tests (test)",
                        "method App.bothSuites() is only used from tests (integrationTest, test)",
                        "method App.testOnlyAndDeadCode() is only used from tests (test) and unused code",
                        "method App.dead() is never used",
                        "method App.callsHelper() is only used from tests (test)",
                        "method App.calledByTestOnly() is only used by unused code",
                        "method App.reallyUnused() is never used",
                        "class a.TestFixture is never used"),
                findings(src, test, it));

        // Without the roots, test classes are just unreachable main code, so their callees lose the attribution.
        assertEquals(
                Set.of(
                        "method App.unitOnly() is only used by unused code",
                        "method App.bothSuites() is only used by unused code",
                        "method App.testOnlyAndDeadCode() is only used by unused code",
                        "method App.dead() is never used",
                        "method App.callsHelper() is only used by unused code",
                        "method App.calledByTestOnly() is only used by unused code",
                        "method App.reallyUnused() is never used",
                        "class a.TestFixture is never used",
                        "class a.AppTest is never used",
                        "class a.AppIT is never used"),
                findings(src));
    }

    @Test
    void reportsNothingWhenCompilationFails() {
        var result = Harness.run(sources("""
                package a;
                public class App { void unused() { } void broken() { undefined(); } }
                """));
        assertTrue(result.findings().isEmpty());
        assertTrue(!result.errors().isEmpty());
    }
}
