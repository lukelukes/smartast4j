package smartast4j.cli;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TerminalCapabilitiesTest {

    @Test
    void detectsColourIndependentlyPerStream() {
        TerminalEnv env = TerminalEnv.builder()
                .stdoutTty(false)
                .stderrTty(true)
                .stdinTty(false)
                .build();
        EffectiveConfig cfg = ConfigLoader.load(env, null, Map.of(), List.of());
        TerminalCapabilities caps = TerminalCapabilities.from(env, cfg);

        assertFalse(caps.stdoutStyle().colorEnabled());
        assertFalse(caps.stdoutStyle().stylingEnabled());
        assertTrue(caps.stderrStyle().colorEnabled());
        assertTrue(caps.stderrStyle().stylingEnabled());
        assertTrue(caps.animationsEnabled());
    }

    @Test
    void respectsColourPrecedenceNoColorBeatsForceColorAndFlagOverridesAll() {
        // NO_COLOR beats FORCE_COLOR; bold/faint still allowed on non-dumb TTY
        TerminalEnv noColorAndForce = TerminalEnv.builder()
                .stdoutTty(true)
                .stderrTty(false)
                .putEnv("NO_COLOR", "1")
                .putEnv("FORCE_COLOR", "1")
                .build();
        EffectiveConfig autoCfg = ConfigLoader.load(noColorAndForce, null, Map.of(), List.of());
        TerminalCapabilities caps = TerminalCapabilities.from(noColorAndForce, autoCfg);
        assertFalse(caps.stdoutStyle().colorEnabled());
        assertTrue(caps.stdoutStyle().stylingEnabled());
        assertFalse(caps.stderrStyle().colorEnabled());
        assertFalse(caps.stderrStyle().stylingEnabled());

        // --color=always overrides NO_COLOR and non-TTY
        EffectiveConfig alwaysCfg =
                ConfigLoader.load(noColorAndForce, null, Map.of(ConfigKey.COLOR, "always"), List.of());
        TerminalCapabilities alwaysCaps = TerminalCapabilities.from(noColorAndForce, alwaysCfg);
        assertTrue(alwaysCaps.stdoutStyle().colorEnabled());
        assertTrue(alwaysCaps.stderrStyle().colorEnabled());

        // SMARTAST4J_NO_COLOR disables both colour and styling even with FORCE_COLOR
        TerminalEnv appNoColor = TerminalEnv.builder()
                .stdoutTty(true)
                .putEnv("SMARTAST4J_NO_COLOR", "1")
                .putEnv("FORCE_COLOR", "1")
                .build();
        TerminalCapabilities appNoColorCaps =
                TerminalCapabilities.from(appNoColor, ConfigLoader.load(appNoColor, null, Map.of(), List.of()));
        assertFalse(appNoColorCaps.stdoutStyle().colorEnabled());
        assertFalse(appNoColorCaps.stdoutStyle().stylingEnabled());

        // FORCE_COLOR=1 enables colour on non-TTY; FORCE_COLOR=0 does not
        TerminalEnv forceOn = TerminalEnv.builder()
                .stdoutTty(false)
                .putEnv("FORCE_COLOR", "1")
                .build();
        assertTrue(TerminalCapabilities.from(forceOn, ConfigLoader.load(forceOn, null, Map.of(), List.of()))
                .stdoutStyle()
                .colorEnabled());

        TerminalEnv forceZero = TerminalEnv.builder()
                .stdoutTty(false)
                .putEnv("FORCE_COLOR", "0")
                .build();
        assertFalse(TerminalCapabilities.from(forceZero, ConfigLoader.load(forceZero, null, Map.of(), List.of()))
                .stdoutStyle()
                .colorEnabled());
    }

    @Test
    void termDumbEnablesLinearModeAsciiAndDisablesColourAndAnimations() {
        TerminalEnv dumb = TerminalEnv.builder()
                .stdoutTty(true)
                .stderrTty(true)
                .utf8(true)
                .putEnv("TERM", "dumb")
                .build();
        EffectiveConfig cfg = ConfigLoader.load(dumb, null, Map.of(), List.of());
        TerminalCapabilities caps = TerminalCapabilities.from(dumb, cfg);

        assertTrue(caps.accessible());
        assertTrue(caps.ascii());
        assertEquals(Glyphs.ASCII, caps.glyphs());
        assertFalse(caps.animationsEnabled());
        assertFalse(caps.stdoutStyle().colorEnabled());
        assertFalse(caps.stdoutStyle().stylingEnabled());
        assertFalse(caps.stderrStyle().colorEnabled());
    }

    @Test
    void asciiFallbackTriggersOnNonUtf8OrSmartast4jAscii() {
        TerminalEnv nonUtf8 = TerminalEnv.builder().utf8(false).build();
        TerminalCapabilities nonUtf8Caps =
                TerminalCapabilities.from(nonUtf8, ConfigLoader.load(nonUtf8, null, Map.of(), List.of()));
        assertEquals(Glyphs.ASCII, nonUtf8Caps.glyphs());

        TerminalEnv asciiEnv =
                TerminalEnv.builder().utf8(true).putEnv("SMARTAST4J_ASCII", "1").build();
        TerminalCapabilities asciiCaps =
                TerminalCapabilities.from(asciiEnv, ConfigLoader.load(asciiEnv, null, Map.of(), List.of()));
        assertEquals(Glyphs.ASCII, asciiCaps.glyphs());
    }

    @Test
    void streamStyleUsesSafeAnsi16PaletteOnly() {
        StreamStyle full = new StreamStyle(true, true);
        assertEquals("\u001B[1mHEAD\u001B[0m", full.header("HEAD"));
        assertEquals("\u001B[36mcom.acme.Foo\u001B[39m", full.symbol("com.acme.Foo"));
        assertEquals("\u001B[2mmuted\u001B[22m", full.muted("muted"));
        assertEquals("\u001B[32m✓\u001B[39m", full.success("✓"));
        assertEquals("\u001B[1;35m!\u001B[0m", full.warning("!"));
        assertEquals("\u001B[1;31msmartast4j:\u001B[0m", full.error("smartast4j:"));

        // Plain mode emits zero escape sequences
        assertEquals("x", StreamStyle.PLAIN.symbol("x"));
        assertEquals("x", StreamStyle.PLAIN.header("x"));
        assertEquals("x", StreamStyle.PLAIN.error("x"));

        // Bold-only (NO_COLOR on TTY) omits colour codes (31/32/35/36)
        StreamStyle boldOnly = new StreamStyle(false, true);
        assertEquals("com.acme.Foo", boldOnly.symbol("com.acme.Foo"));
        assertEquals("\u001B[1mHEAD\u001B[0m", boldOnly.header("HEAD"));
        assertEquals("\u001B[1msmartast4j:\u001B[0m", boldOnly.error("smartast4j:"));
    }

    @Test
    void displayWidthMeasuresAnsiAndWideCharactersCorrectly() {
        String colored = new StreamStyle(true, true).symbol("Payload");
        assertEquals(7, DisplayWidth.columns(colored));

        // Each CJK ideograph occupies 2 display cells
        assertEquals(4, DisplayWidth.columns("中文"));
        assertEquals("中…", DisplayWidth.truncateEnd("中文测试", 3, "…"));
        assertTrue(DisplayWidth.columns(DisplayWidth.truncateEnd("中文测试", 4, "…")) <= 4);

        String path = "core/src/main/java/com/acme/payload/JsonPayload.java:14";
        String mid = DisplayWidth.truncateMiddle(path, 30, "…");
        assertTrue(DisplayWidth.columns(mid) <= 30, mid);
        assertTrue(mid.contains("…"), mid);
        assertTrue(mid.endsWith("Payload.java:14"), mid);

        assertEquals("foo   ", DisplayWidth.padRight("foo", 6));
        assertEquals("中文  ", DisplayWidth.padRight("中文", 6));
    }
}
