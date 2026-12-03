package smartast4j.javac;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.networknt.schema.JsonSchema;
import com.networknt.schema.JsonSchemaFactory;
import com.networknt.schema.SpecVersion;
import com.networknt.schema.ValidationMessage;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import smartast4j.core.Json;
import smartast4j.linter.Reports;

import java.io.InputStream;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static smartast4j.javac.Harness.findings;
import static smartast4j.javac.Harness.sources;
import static smartast4j.javac.Harness.sourcesUnder;

class ReportsTest {
    static final ObjectMapper MAPPER = new ObjectMapper();

    @TempDir
    static Path dir;

    static JsonNode json;
    static JsonNode sarif;

    @BeforeAll
    static void analyze() throws Exception {
        var src = new LinkedHashMap<>(sources("""
                package a;
                public class App {
                    public static void main(String[] args) { }
                    void generic(java.util.List<String> list, int[] ints, String... rest) { }
                    private int written;
                    App() { written = 1; }
                    void testOnly() { }
                }
                """));
        src.putAll(sourcesUnder("test", """
                package a;
                class AppTest { void t() { new App().testOnly(); } }
                """));
        findings(
                src,
                "testSourceSet.test=/src/test",
                "reportBaseDir=/src",
                "jsonReport=" + dir.resolve("r.json"),
                "sarifReport=" + dir.resolve("r.sarif"));
        json = MAPPER.readTree(dir.resolve("r.json").toFile());
        sarif = MAPPER.readTree(dir.resolve("r.sarif").toFile());
    }

    @Test
    void jsonCarriesStableIdsReasonsAndTestSourceSets() throws Exception {
        assertEquals("smartast4j", json.get("tool").asText());
        assertEquals(1, json.get("schemaVersion").asInt());
        assertEquals(MAPPER.readTree("""
                [
                  {"file": "/src/a/App.java", "path": "a/App.java", "line": 4, "column": 10, "kind": "method",
                   "name": "App.generic(List, int[], String[])",
                   "qualifiedName": "a.App#generic(java.util.List,int[],java.lang.String[])",
                   "reason": "never-used", "testSourceSets": [], "alsoUsedByUnusedCode": false,
                   "message": "method App.generic(List, int[], String[]) is never used"},
                  {"file": "/src/a/App.java", "path": "a/App.java", "line": 5, "column": 17, "kind": "field",
                   "name": "App.written", "qualifiedName": "a.App#written", "reason": "assigned-never-read",
                   "testSourceSets": [], "alsoUsedByUnusedCode": false,
                   "message": "field App.written is assigned but never read"},
                  {"file": "/src/a/App.java", "path": "a/App.java", "line": 6, "column": 5, "kind": "constructor",
                   "name": "App()", "qualifiedName": "a.App#App()", "reason": "only-used-from-tests",
                   "testSourceSets": ["test"], "alsoUsedByUnusedCode": false,
                   "message": "constructor App() is only used from tests (test)"},
                  {"file": "/src/a/App.java", "path": "a/App.java", "line": 7, "column": 10, "kind": "method",
                   "name": "App.testOnly()", "qualifiedName": "a.App#testOnly()", "reason": "only-used-from-tests",
                   "testSourceSets": ["test"], "alsoUsedByUnusedCode": false,
                   "message": "method App.testOnly() is only used from tests (test)"}
                ]
                """), json.get("findings"));
    }

    @Test
    void sarifValidatesAgainstTheOfficialSchema() throws Exception {
        try (InputStream schemaJson = ReportsTest.class.getResourceAsStream("/sarif-schema-2.1.0.json")) {
            JsonSchema schema =
                    JsonSchemaFactory.getInstance(SpecVersion.VersionFlag.V4).getSchema(schemaJson);
            Set<ValidationMessage> errors = schema.validate(sarif);
            assertEquals(Set.of(), errors);
        }
    }

    @Test
    void sarifUsesRepoRelativeUrisRulesAndDeclarationFingerprints() {
        JsonNode run = sarif.get("runs").get(0);
        assertEquals("smartast4j", run.at("/tool/driver/name").asText());
        assertEquals("file:///src/", run.at("/originalUriBaseIds/SRCROOT/uri").asText());
        assertEquals(
                List.of("never-used", "only-used-by-unused-code", "assigned-never-read", "only-used-from-tests"),
                MAPPER.convertValue(run.at("/tool/driver/rules").findValues("id"), List.class).stream()
                        .map(n -> ((JsonNode) MAPPER.valueToTree(n)).asText())
                        .toList());
        JsonNode result = run.get("results").get(3);
        assertEquals("only-used-from-tests", result.get("ruleId").asText());
        assertEquals(3, result.get("ruleIndex").asInt());
        assertEquals(
                "a/App.java",
                result.at("/locations/0/physicalLocation/artifactLocation/uri").asText());
        assertEquals(
                "SRCROOT",
                result.at("/locations/0/physicalLocation/artifactLocation/uriBaseId")
                        .asText());
        assertEquals(
                7, result.at("/locations/0/physicalLocation/region/startLine").asInt());
        assertEquals(
                10,
                result.at("/locations/0/physicalLocation/region/startColumn").asInt());
        assertEquals(
                "a.App#testOnly()",
                result.at("/locations/0/logicalLocations/0/fullyQualifiedName").asText());
        assertEquals(
                "function", result.at("/locations/0/logicalLocations/0/kind").asText());
        assertEquals(
                "a.App#testOnly()|only-used-from-tests",
                result.at("/partialFingerprints/smartast4jDeclaration~1v1").asText());
        assertEquals("test", result.at("/properties/testSourceSets/0").asText());
    }

    @Test
    void emptyRunsProduceValidEmptyReports(@TempDir Path out) throws Exception {
        findings(sources("""
                package a;
                public class App { public static void main(String[] args) { } }
                """), "jsonReport=" + out.resolve("r.json"), "sarifReport=" + out.resolve("r.sarif"));
        assertEquals(
                0,
                MAPPER.readTree(out.resolve("r.json").toFile()).get("findings").size());
        assertEquals(
                0,
                MAPPER.readTree(out.resolve("r.sarif").toFile())
                        .at("/runs/0/results")
                        .size());
    }

    @Test
    void escapesJsonStrings() {
        StringBuilder sb = new StringBuilder();
        Json.string("q\"b\\n\n\t\u0001é", sb);
        assertEquals("\"q\\\"b\\\\n\\n\\t\\u0001é\"", sb.toString());
    }

    @Test
    void pathsOutsideTheBaseDirStayAbsolute() {
        assertEquals("/elsewhere/A.java", Reports.relative(Path.of("/elsewhere/A.java"), Path.of("/src")));
        assertEquals("a/A.java", Reports.relative(Path.of("/src/a/A.java"), Path.of("/src")));
    }
}
