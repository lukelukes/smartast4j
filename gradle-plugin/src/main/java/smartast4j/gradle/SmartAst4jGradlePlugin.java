package smartast4j.gradle;

import org.gradle.api.Action;
import org.gradle.api.GradleException;
import org.gradle.api.Plugin;
import org.gradle.api.Project;
import org.gradle.api.Task;
import org.gradle.api.file.ConfigurableFileCollection;
import org.gradle.api.file.Directory;
import org.gradle.api.file.ProjectLayout;
import org.gradle.api.file.RegularFile;
import org.gradle.api.plugins.JavaPluginExtension;
import org.gradle.api.provider.MapProperty;
import org.gradle.api.provider.Provider;
import org.gradle.api.tasks.PathSensitivity;
import org.gradle.api.tasks.SourceSet;
import org.gradle.api.tasks.SourceSetContainer;
import org.gradle.api.tasks.TaskProvider;
import org.gradle.api.tasks.compile.CompileOptions;
import org.gradle.api.tasks.compile.JavaCompile;

import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

/**
 * Adds {@code smartast4j} (dead-code check wired into {@code check}) and {@code smartast4jIndex} (cached semantic
 * graph extraction to {@code build/smartast4j/graph.jsonl}).
 */
public class SmartAst4jGradlePlugin implements Plugin<Project> {
    public static final String TASK_NAME = "smartast4j";
    public static final String INDEX_TASK_NAME = "smartast4jIndex";

    @Override
    public void apply(Project project) {
        SmartAst4jExtension ext = project.getExtensions().create("smartast4j", SmartAst4jExtension.class);
        ext.getBeanConventions().convention(true);
        ext.getReportEnumConstants().convention(false);
        ext.getFailOnFindings().convention(false);
        project.getPluginManager().withPlugin("java", plugin -> {
            SourceSetContainer sourceSets =
                    project.getExtensions().getByType(JavaPluginExtension.class).getSourceSets();
            ext.getTestSourceSets()
                    .convention(project.provider(() -> sourceSets.getNames().stream()
                            .filter(n -> !n.equals(SourceSet.MAIN_SOURCE_SET_NAME))
                            .sorted()
                            .toList()));
            configure(project, ext);
        });
    }

    private static void configure(Project project, SmartAst4jExtension ext) {
        ProjectLayout layout = project.getLayout();
        SourceSetContainer sourceSets =
                project.getExtensions().getByType(JavaPluginExtension.class).getSourceSets();
        SourceSet main = sourceSets.getByName(SourceSet.MAIN_SOURCE_SET_NAME);
        TaskProvider<JavaCompile> compileJava =
                project.getTasks().named(main.getCompileJavaTaskName(), JavaCompile.class);
        Provider<RegularFile> report = layout.getBuildDirectory().file("reports/smartast4j/main.txt");
        Provider<RegularFile> jsonReport = layout.getBuildDirectory().file("reports/smartast4j/main.json");
        Provider<RegularFile> sarifReport = layout.getBuildDirectory().file("reports/smartast4j/main.sarif");
        Provider<RegularFile> graphOut = layout.getBuildDirectory().file("smartast4j/graph.jsonl");
        String modulePath = project.getPath();

        TaskProvider<ExtractJavacPlugin> extract = project.getTasks()
                .register("smartast4jExtractJavacPlugin", ExtractJavacPlugin.class, t -> {
                    t.setDescription("Extracts the smartast4j javac plugin.");
                    t.getChecksum().set(project.getProviders().provider(ExtractJavacPlugin::embeddedChecksum));
                    t.getJar().set(layout.getBuildDirectory().file("smartast4j/smartast4j-javac.jar"));
                });

        TaskProvider<JavaCompile> smartast4j = project.getTasks().register(TASK_NAME, JavaCompile.class, t -> {
            t.setGroup("verification");
            t.setDescription("Reports main-code declarations that nothing in main code uses.");

            List<SourceSet> tests = configureCompilation(
                    project,
                    sourceSets,
                    main,
                    compileJava,
                    extract,
                    ext,
                    t,
                    layout.getBuildDirectory().dir("smartast4j/generated"),
                    layout.getBuildDirectory().dir("smartast4j/classes"));

            SmartAst4jArguments args = project.getObjects().newInstance(SmartAst4jArguments.class);
            args.getEntryPointAnnotations().set(ext.getEntryPointAnnotations());
            args.getKeepAllMembersAnnotations().set(ext.getKeepAllMembersAnnotations());
            args.getInstantiatedAnnotations().set(ext.getInstantiatedAnnotations());
            args.getExcludeClasses().set(ext.getExcludeClasses());
            args.getBeanConventions().set(ext.getBeanConventions());
            args.getReportEnumConstants().set(ext.getReportEnumConstants());
            args.getResourceDirs().from(main.getResources().getSourceDirectories());
            putTestSourceRoots(args.getTestSourceRoots(), tests);
            args.getGeneratedDir().set(t.getOptions().getGeneratedSourceOutputDirectory());
            args.getReport().set(report);
            args.getJsonReport().set(jsonReport);
            args.getSarifReport().set(sarifReport);
            args.getReportBaseDir().set(project.getRootProject().getLayout().getProjectDirectory());
            args.getConfigFile().set(layout.getBuildDirectory().file("smartast4j/config.properties"));
            t.getOptions().getCompilerArgumentProviders().add(args);

            t.getInputs()
                    .files(project.files(main.getResources().getSourceDirectories())
                            .getAsFileTree()
                            .matching(f -> f.include(
                                    "META-INF/services/**", "META-INF/spring.factories", "META-INF/spring/*.imports")))
                    .withPropertyName("smartast4jResourceEntryPoints")
                    .withPathSensitivity(PathSensitivity.RELATIVE);
            t.getInputs().property("smartast4jFailOnFindings", ext.getFailOnFindings());
            t.getOutputs().file(report).withPropertyName("smartast4jReport");
            t.getOutputs().file(jsonReport).withPropertyName("smartast4jJsonReport");
            t.getOutputs().file(sarifReport).withPropertyName("smartast4jSarifReport");
            t.doFirst(new StripWarningFlags(report));
            t.doLast(new CheckReport(report, ext.getFailOnFindings()));
        });

        project.getTasks().register(INDEX_TASK_NAME, JavaCompile.class, t -> {
            t.setGroup("build");
            t.setDescription("Extracts the smartast4j semantic graph to build/smartast4j/graph.jsonl.");

            List<SourceSet> tests = configureCompilation(
                    project,
                    sourceSets,
                    main,
                    compileJava,
                    extract,
                    ext,
                    t,
                    layout.getBuildDirectory().dir("smartast4j/index/generated"),
                    layout.getBuildDirectory().dir("smartast4j/index/classes"));

            SmartAst4jIndexArguments args = project.getObjects().newInstance(SmartAst4jIndexArguments.class);
            args.getModule().set(modulePath);
            args.getTestSourceSetNames()
                    .set(tests.stream().map(SourceSet::getName).toList());
            putTestSourceRoots(args.getTestSourceRoots(), tests);
            args.getGeneratedDir().set(t.getOptions().getGeneratedSourceOutputDirectory());
            args.getGraphOut().set(graphOut);
            args.getConfigFile().set(layout.getBuildDirectory().file("smartast4j/index/config.properties"));
            t.getOptions().getCompilerArgumentProviders().add(args);

            t.getOutputs().file(graphOut).withPropertyName("smartast4jGraph");
            t.doFirst(new StripWarningFlags(graphOut));
            t.doLast(new VerifyGraphOutput(graphOut));
        });

        project.getTasks().named("check").configure(check -> check.dependsOn(smartast4j));
    }

    private static List<SourceSet> configureCompilation(
            Project project,
            SourceSetContainer sourceSets,
            SourceSet main,
            TaskProvider<JavaCompile> compileJava,
            TaskProvider<ExtractJavacPlugin> extract,
            SmartAst4jExtension ext,
            JavaCompile t,
            Provider<Directory> generatedDir,
            Provider<Directory> classesDir) {
        // Mirror compileJava so the code compiles the same way (toolchain, release, processors such as Lombok).
        JavaCompile cj = compileJava.get();
        CompileOptions options = t.getOptions();
        CompileOptions source = cj.getOptions();
        List<SourceSet> tests = new ArrayList<>();
        for (String name : ext.getTestSourceSets().get()) {
            SourceSet ss = sourceSets.findByName(name);
            if (ss == null) {
                throw new GradleException(
                        "smartast4j.testSourceSets: no source set '" + name + "'. Available: " + sourceSets.getNames());
            }
            if (ss != main) tests.add(ss);
        }
        // One compilation over main and tests. Their own class outputs must not shadow the sources.
        ConfigurableFileCollection ownOutputs = project.files(main.getOutput());
        ConfigurableFileCollection classpath = project.files(main.getCompileClasspath());
        ConfigurableFileCollection processorPath = project.files(main.getAnnotationProcessorPath());
        t.source(main.getJava());
        for (SourceSet ss : tests) {
            t.source(ss.getJava());
            ownOutputs.from(ss.getOutput());
            classpath.from(ss.getCompileClasspath());
            processorPath.from(ss.getAnnotationProcessorPath());
        }
        t.setClasspath(classpath.minus(ownOutputs));
        t.getJavaCompiler().set(cj.getJavaCompiler());
        t.setSourceCompatibility(cj.getSourceCompatibility());
        t.setTargetCompatibility(cj.getTargetCompatibility());
        options.getRelease().set(source.getRelease());
        options.setEncoding(source.getEncoding());
        options.setFork(source.isFork());
        options.getForkOptions().setMemoryMaximumSize(source.getForkOptions().getMemoryMaximumSize());
        options.getForkOptions().setJvmArgs(source.getForkOptions().getJvmArgs());
        options.setCompilerArgs(withoutWarningFlags(source.getCompilerArgs()));
        options.setIncremental(false); // the analysis needs the whole program
        options.setAnnotationProcessorPath(
                processorPath.plus(project.files(extract.flatMap(ExtractJavacPlugin::getJar))));
        options.getGeneratedSourceOutputDirectory().set(generatedDir);
        t.getDestinationDirectory().set(classesDir);
        return tests;
    }

    private static void putTestSourceRoots(MapProperty<String, String> target, List<SourceSet> tests) {
        for (SourceSet ss : tests) {
            target.put(
                    ss.getName(),
                    ss.getJava()
                            .getSourceDirectories()
                            .getElements()
                            .map(dirs -> dirs.stream()
                                    .map(d -> d.getAsFile().getAbsolutePath())
                                    .collect(Collectors.joining(File.pathSeparator))));
        }
    }

    /** Lint output from a second compile is noise, and -Werror would turn our own warnings into failures. */
    static List<String> withoutWarningFlags(List<String> args) {
        List<String> result = new ArrayList<>();
        for (String arg : args) {
            if (!arg.equals("-Werror") && !arg.startsWith("-Xlint")) result.add(arg);
        }
        return result;
    }

    /** Applied again at execution, because {@code tasks.withType(JavaCompile)} blocks also configure this task. */
    private static final class StripWarningFlags implements Action<Task> {
        private final Provider<RegularFile> report;

        StripWarningFlags(Provider<RegularFile> report) {
            this.report = report;
        }

        @Override
        public void execute(Task task) {
            CompileOptions options = ((JavaCompile) task).getOptions();
            options.setCompilerArgs(withoutWarningFlags(options.getCompilerArgs()));
            try {
                Files.deleteIfExists(report.get().getAsFile().toPath()); // never let a stale report pass the check
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }
    }

    private static final class CheckReport implements Action<Task> {
        private final Provider<RegularFile> report;
        private final Provider<Boolean> failOnFindings;

        CheckReport(Provider<RegularFile> report, Provider<Boolean> failOnFindings) {
            this.report = report;
            this.failOnFindings = failOnFindings;
        }

        @Override
        public void execute(Task task) {
            File file = report.get().getAsFile();
            if (!file.isFile()) {
                throw new GradleException("smartast4j: the compiler plugin did not write " + file
                        + ". Is another plugin replacing javac's -Xplugin or processor path?");
            }
            long count;
            try {
                count = Files.readAllLines(file.toPath()).stream()
                        .filter(l -> !l.isBlank())
                        .count();
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
            if (count == 0) {
                task.getLogger().info("smartast4j: no unused declarations");
                return;
            }
            String message = "smartast4j: " + count + " unused declaration" + (count == 1 ? "" : "s") + ". Report: "
                    + file.toURI() + " (also .json, .sarif)";
            if (failOnFindings.get()) throw new GradleException(message);
            task.getLogger().warn(message);
        }
    }

    private static final class VerifyGraphOutput implements Action<Task> {
        private final Provider<RegularFile> graphFile;

        VerifyGraphOutput(Provider<RegularFile> graphFile) {
            this.graphFile = graphFile;
        }

        @Override
        public void execute(Task task) {
            File file = graphFile.get().getAsFile();
            if (!file.isFile()) {
                throw new GradleException("smartast4jIndex: the compiler plugin did not write " + file
                        + ". Is another plugin replacing javac's -Xplugin or processor path?");
            }
        }
    }
}
