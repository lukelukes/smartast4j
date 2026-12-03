package smartast4j.gradle;

import org.gradle.api.file.ConfigurableFileCollection;
import org.gradle.api.file.DirectoryProperty;
import org.gradle.api.file.RegularFileProperty;
import org.gradle.api.provider.ListProperty;
import org.gradle.api.provider.MapProperty;
import org.gradle.api.provider.Property;
import org.gradle.api.tasks.Input;
import org.gradle.api.tasks.Internal;
import org.gradle.process.CommandLineArgumentProvider;

import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.io.Writer;
import java.nio.file.Files;
import java.util.List;
import java.util.Properties;
import java.util.stream.Collectors;

/**
 * Writes the analyzer config and returns the javac flags that load it. The config goes through a file because
 * javac splits {@code -Xplugin} arguments on whitespace.
 */
public abstract class SmartAst4jArguments implements CommandLineArgumentProvider {
    @Input
    public abstract ListProperty<String> getEntryPointAnnotations();

    @Input
    public abstract ListProperty<String> getKeepAllMembersAnnotations();

    @Input
    public abstract ListProperty<String> getInstantiatedAnnotations();

    @Input
    public abstract ListProperty<String> getExcludeClasses();

    @Input
    public abstract Property<Boolean> getBeanConventions();

    @Input
    public abstract Property<Boolean> getReportEnumConstants();

    /** Fingerprinted separately on the task, restricted to the META-INF files that matter. */
    @Internal
    public abstract ConfigurableFileCollection getResourceDirs();

    /** Test source set name to path-separated source roots. The sources themselves are task inputs already. */
    @Internal
    public abstract MapProperty<String, String> getTestSourceRoots();

    @Internal
    public abstract DirectoryProperty getGeneratedDir();

    @Internal
    public abstract RegularFileProperty getReport();

    @Internal
    public abstract RegularFileProperty getJsonReport();

    @Internal
    public abstract RegularFileProperty getSarifReport();

    /** JSON/SARIF paths are relative to this. */
    @Internal
    public abstract DirectoryProperty getReportBaseDir();

    @Internal
    public abstract RegularFileProperty getConfigFile();

    @Override
    public Iterable<String> asArguments() {
        Properties props = new Properties();
        props.setProperty(
                "entryPointAnnotations",
                String.join(",", getEntryPointAnnotations().get()));
        props.setProperty(
                "keepAllMembersAnnotations",
                String.join(",", getKeepAllMembersAnnotations().get()));
        props.setProperty(
                "instantiatedAnnotations",
                String.join(",", getInstantiatedAnnotations().get()));
        props.setProperty("excludeClasses", String.join(",", getExcludeClasses().get()));
        props.setProperty("beanConventions", getBeanConventions().get().toString());
        props.setProperty("reportEnumConstants", getReportEnumConstants().get().toString());
        props.setProperty(
                "resourceDirs",
                getResourceDirs().getFiles().stream()
                        .map(File::getAbsolutePath)
                        .collect(Collectors.joining(File.pathSeparator)));
        props.setProperty("generatedDir", getGeneratedDir().get().getAsFile().getAbsolutePath());
        props.setProperty("report", getReport().get().getAsFile().getAbsolutePath());
        props.setProperty("jsonReport", getJsonReport().get().getAsFile().getAbsolutePath());
        props.setProperty("sarifReport", getSarifReport().get().getAsFile().getAbsolutePath());
        props.setProperty("reportBaseDir", getReportBaseDir().get().getAsFile().getAbsolutePath());
        getTestSourceRoots().get().forEach((name, roots) -> props.setProperty("testSourceSet." + name, roots));

        File config = getConfigFile().get().getAsFile();
        try {
            Files.createDirectories(config.getParentFile().toPath());
            try (Writer w = Files.newBufferedWriter(config.toPath())) {
                props.store(w, "smartast4j analyzer config (generated)");
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return List.of(
                "-Xplugin:SmartAst4j config=" + config.toURI(),
                // Stop after flow analysis: the analyzer has everything it needs and no class files get written.
                "-XDshould-stop.ifNoError=FLOW");
    }
}
