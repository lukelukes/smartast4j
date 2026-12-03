package smartast4j.gradle;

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

/**
 * Writes the index-only analyzer config and returns the javac flags that load it.
 */
public abstract class SmartAst4jIndexArguments implements CommandLineArgumentProvider {
    @Input
    public abstract Property<String> getModule();

    @Input
    public abstract ListProperty<String> getTestSourceSetNames();

    /** Test source set name to path-separated source roots. The sources themselves are task inputs already. */
    @Internal
    public abstract MapProperty<String, String> getTestSourceRoots();

    @Internal
    public abstract DirectoryProperty getGeneratedDir();

    @Internal
    public abstract RegularFileProperty getGraphOut();

    @Internal
    public abstract RegularFileProperty getConfigFile();

    @Override
    public Iterable<String> asArguments() {
        Properties props = new Properties();
        props.setProperty("lint", "false");
        props.setProperty("module", getModule().get());
        props.setProperty("generatedDir", getGeneratedDir().get().getAsFile().getAbsolutePath());
        props.setProperty("graphOut", getGraphOut().get().getAsFile().getAbsolutePath());
        getTestSourceRoots().get().forEach((name, roots) -> props.setProperty("testSourceSet." + name, roots));

        File config = getConfigFile().get().getAsFile();
        try {
            Files.createDirectories(config.getParentFile().toPath());
            try (Writer w = Files.newBufferedWriter(config.toPath())) {
                props.store(w, "smartast4j index config (generated)");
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
