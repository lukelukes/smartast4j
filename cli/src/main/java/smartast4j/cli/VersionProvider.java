package smartast4j.cli;

import picocli.CommandLine;

import java.io.IOException;
import java.io.InputStream;
import java.util.Properties;

/** Reads the build version from the generated {@code smartast4j-cli.properties} resource or jar manifest. */
public final class VersionProvider implements CommandLine.IVersionProvider {
    private static final String RESOURCE = "/smartast4j-cli.properties";

    @Override
    public String[] getVersion() {
        return new String[] {"smartast4j " + version()};
    }

    public static String version() {
        try (InputStream in = VersionProvider.class.getResourceAsStream(RESOURCE)) {
            if (in != null) {
                Properties props = new Properties();
                props.load(in);
                String v = props.getProperty("version");
                if (v != null && !v.isBlank()) return v.trim();
            }
        } catch (IOException ignored) {
            // fall through to manifest
        }
        String impl = VersionProvider.class.getPackage().getImplementationVersion();
        return (impl != null && !impl.isBlank()) ? impl : "dev";
    }
}
