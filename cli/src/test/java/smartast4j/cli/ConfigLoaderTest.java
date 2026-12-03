package smartast4j.cli;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ConfigLoaderTest {

    @Test
    void appliesUnifiedSixLayerPrecedence(@TempDir Path tmp) throws IOException {
        Path systemCfg = tmp.resolve("etc/config.properties");
        Path userCfg = tmp.resolve("xdg/smartast4j/config.properties");
        Path projectDir = tmp.resolve("repo");
        Path projectCfg = projectDir.resolve(ConfigLoader.PROJECT_CONFIG_FILENAME);

        Files.createDirectories(systemCfg.getParent());
        Files.createDirectories(userCfg.getParent());
        Files.createDirectories(projectDir);

        // Layer 5 (system): sets hints, animations, tests, refresh, color
        Files.writeString(systemCfg, """
                hints=false
                animations=none
                tests=true
                refresh=false
                color=never
                """);
        // Layer 4 (user): overrides animations, tests, refresh, color
        Files.writeString(userCfg, """
                animations=auto
                tests=false
                refresh=true
                color=always
                """);
        // Layer 3 (project): overrides tests, refresh, color
        Files.writeString(projectCfg, """
                tests=true
                refresh=false
                color=never
                """);

        // Layer 2 (env): overrides refresh, color
        TerminalEnv env = TerminalEnv.builder()
                .workingDir(tmp)
                .systemConfigFile(systemCfg)
                .userConfigFile(userCfg)
                .putEnv("SMARTAST4J_REFRESH", "1")
                .putEnv("SMARTAST4J_COLOR", "always")
                .build();

        // Layer 1 (flags + -c): overrides color (and -c last-wins)
        EffectiveConfig cfg = ConfigLoader.load(
                env,
                projectDir,
                Map.of(ConfigKey.COLOR, "never"),
                List.of("fail-on-findings=true", "failOnFindings=false"));

        // DEFAULT (untouched)
        assertEquals(ConfigOrigin.DEFAULT, cfg.get(ConfigKey.FULL).origin());
        assertFalse(cfg.full());

        // SYSTEM wins over DEFAULT
        assertEquals(ConfigOrigin.SYSTEM, cfg.get(ConfigKey.HINTS).origin());
        assertFalse(cfg.hints());

        // USER wins over SYSTEM
        assertEquals(ConfigOrigin.USER, cfg.get(ConfigKey.ANIMATIONS).origin());
        assertEquals("auto", cfg.animations());

        // PROJECT wins over USER
        assertEquals(ConfigOrigin.PROJECT, cfg.get(ConfigKey.TESTS).origin());
        assertTrue(cfg.tests());

        // ENV wins over PROJECT
        assertEquals(ConfigOrigin.ENV, cfg.get(ConfigKey.REFRESH).origin());
        assertTrue(cfg.refresh());

        // FLAG wins over ENV
        assertEquals(ConfigOrigin.FLAG, cfg.get(ConfigKey.COLOR).origin());
        assertEquals(ColorMode.NEVER, cfg.colorMode());

        // Repeatable -c last wins
        assertEquals(ConfigOrigin.FLAG, cfg.get(ConfigKey.FAIL_ON_FINDINGS).origin());
        assertFalse(cfg.failOnFindings());
    }

    @Test
    void termDumbAutoEnablesAccessibleUnlessOverriddenByFlag(@TempDir Path tmp) {
        TerminalEnv dumb =
                TerminalEnv.builder().workingDir(tmp).putEnv("TERM", "dumb").build();

        EffectiveConfig auto = ConfigLoader.load(dumb, tmp, Map.of(), List.of());
        assertTrue(auto.accessible());
        assertEquals(ConfigOrigin.ENV, auto.get(ConfigKey.ACCESSIBLE).origin());
        assertEquals("TERM=dumb", auto.get(ConfigKey.ACCESSIBLE).source());

        EffectiveConfig overridden = ConfigLoader.load(dumb, tmp, Map.of(ConfigKey.ACCESSIBLE, "false"), List.of());
        assertFalse(overridden.accessible());
        assertEquals(ConfigOrigin.FLAG, overridden.get(ConfigKey.ACCESSIBLE).origin());
    }

    @Test
    void rejectsUnknownKeysAndInvalidValuesWithUsageExitCode(@TempDir Path tmp) {
        TerminalEnv env = TerminalEnv.builder().workingDir(tmp).build();

        CliException unknownKey =
                assertThrows(CliException.class, () -> ConfigLoader.load(env, tmp, Map.of(), List.of("bogus=true")));
        assertEquals(ExitCodes.USAGE_ERROR, unknownKey.exitCode());

        CliException badFormat =
                assertThrows(CliException.class, () -> ConfigLoader.load(env, tmp, Map.of(), List.of("noequals")));
        assertEquals(ExitCodes.USAGE_ERROR, badFormat.exitCode());

        CliException badBool =
                assertThrows(CliException.class, () -> ConfigLoader.load(env, tmp, Map.of(), List.of("refresh=maybe")));
        assertEquals(ExitCodes.USAGE_ERROR, badBool.exitCode());
    }

    @Test
    void resolvesUserConfigPathFromXdgConfigHome() {
        Path home = Path.of("/home/alice");
        assertEquals(
                Path.of("/home/alice/.config/smartast4j/config.properties"),
                TerminalEnv.resolveUserConfigFile(Map.of(), home));
        assertEquals(
                Path.of("/custom/cfg/smartast4j/config.properties"),
                TerminalEnv.resolveUserConfigFile(Map.of("XDG_CONFIG_HOME", "/custom/cfg"), home));
    }
}
