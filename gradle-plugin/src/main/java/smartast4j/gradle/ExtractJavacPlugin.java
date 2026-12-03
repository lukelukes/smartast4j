package smartast4j.gradle;

import org.gradle.api.DefaultTask;
import org.gradle.api.GradleException;
import org.gradle.api.file.RegularFileProperty;
import org.gradle.api.provider.Property;
import org.gradle.api.tasks.Input;
import org.gradle.api.tasks.OutputFile;
import org.gradle.api.tasks.TaskAction;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/** Copies the embedded javac plugin jar to disk so it can go on the compiler's processor path. */
public abstract class ExtractJavacPlugin extends DefaultTask {
    static final String RESOURCE = "/smartast4j/smartast4j-javac.jar";

    /** Hash of the embedded jar, so a plugin upgrade re-extracts it. */
    @Input
    public abstract Property<String> getChecksum();

    @OutputFile
    public abstract RegularFileProperty getJar();

    @TaskAction
    public void extract() {
        try (InputStream in = open()) {
            Files.copy(in, getJar().get().getAsFile().toPath(), StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    static String embeddedChecksum() {
        try (InputStream in = open()) {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(in.readAllBytes()));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static InputStream open() {
        InputStream in = ExtractJavacPlugin.class.getResourceAsStream(RESOURCE);
        if (in == null) throw new GradleException("smartast4j: embedded javac plugin " + RESOURCE + " is missing");
        return in;
    }
}
