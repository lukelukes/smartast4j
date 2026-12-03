package smartast4j.cli;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/**
 * Extracts the embedded {@code smartast4j-gradle-plugin.jar} and generates a deterministic, content-addressed
 * {@code init.gradle} under {@code $XDG_CACHE_HOME/smartast4j/<sha256>/}.
 */
public final class EmbeddedGradlePlugin {
    static final String RESOURCE = "/smartast4j/smartast4j-gradle-plugin.jar";
    private static final String INIT_TEMPLATE_VERSION = "v1";

    public record Materialized(String sha256, Path pluginJar, Path initScript) {}

    private EmbeddedGradlePlugin() {}

    /** Ensures the plugin jar and {@code init.gradle} exist in {@code cacheRoot/<sha256>/}. */
    public static Materialized materialize(Path cacheRoot) {
        byte[] jarBytes = readEmbeddedJar();
        String sha256 = sha256Hex(jarBytes, INIT_TEMPLATE_VERSION);
        Path dir = cacheRoot.toAbsolutePath().normalize().resolve(sha256);
        Path jarPath = dir.resolve("smartast4j-gradle-plugin.jar");
        Path initPath = dir.resolve("init.gradle");
        String initContent = renderInitScript(jarPath);

        try {
            Files.createDirectories(dir);
            if (!Files.isRegularFile(jarPath) || Files.size(jarPath) != jarBytes.length) {
                writeAtomically(jarPath, jarBytes);
            }
            byte[] initBytes = initContent.getBytes(StandardCharsets.UTF_8);
            if (!Files.isRegularFile(initPath)
                    || !initContent.equals(Files.readString(initPath, StandardCharsets.UTF_8))) {
                writeAtomically(initPath, initBytes);
            }
        } catch (IOException e) {
            throw CliException.runtime(
                    "failed to materialize embedded Gradle plugin into " + dir,
                    "check write permissions on " + cacheRoot + " or set XDG_CACHE_HOME",
                    e);
        }
        return new Materialized(sha256, jarPath, initPath);
    }

    static String renderInitScript(Path jarPath) {
        String escaped = jarPath.toAbsolutePath()
                .normalize()
                .toString()
                .replace("\\", "\\\\")
                .replace("'", "\\'");
        return """
                initscript {
                    dependencies {
                        classpath files('%s')
                    }
                }

                allprojects { proj ->
                    proj.afterEvaluate {
                        if (proj.plugins.hasPlugin('java')
                                && !proj.plugins.hasPlugin('smartast4j')
                                && proj.tasks.findByName('smartast4jIndex') == null) {
                            proj.apply plugin: smartast4j.gradle.SmartAst4jGradlePlugin
                        }
                    }
                }
                """.formatted(escaped);
    }

    static String sha256Hex(byte[] jarBytes, String templateVersion) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            md.update(templateVersion.getBytes(StandardCharsets.UTF_8));
            md.update((byte) 0);
            md.update(jarBytes);
            return HexFormat.of().formatHex(md.digest());
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static byte[] readEmbeddedJar() {
        try (InputStream in = EmbeddedGradlePlugin.class.getResourceAsStream(RESOURCE)) {
            if (in == null) {
                throw CliException.runtime(
                        "embedded Gradle plugin resource " + RESOURCE + " is missing",
                        "rebuild :cli with './gradlew :cli:installDist'",
                        null);
            }
            return in.readAllBytes();
        } catch (IOException e) {
            throw CliException.runtime("failed to read embedded Gradle plugin resource", null, e);
        }
    }

    private static void writeAtomically(Path target, byte[] bytes) throws IOException {
        Path tmp = Files.createTempFile(target.getParent(), target.getFileName().toString() + ".", ".tmp");
        try {
            Files.write(tmp, bytes);
            try {
                Files.move(tmp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException e) {
            Files.deleteIfExists(tmp);
            throw e;
        }
    }
}
