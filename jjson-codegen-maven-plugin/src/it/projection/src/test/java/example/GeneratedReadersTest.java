/*
 *  Copyright 2026 Christian Grobmeier
 *
 *  Licensed under the Apache License, Version 2.0 (the "License");
 *  you may not use this file except in compliance with the License.
 *  You may obtain a copy of the License at
 *
 *  http://www.apache.org/licenses/LICENSE-2.0
 *
 *  Unless required by applicable law or agreed to in writing,
 *  software distributed under the License is distributed
 *  on an "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND,
 *  either express or implied. See the License for the specific
 *  language governing permissions and limitations under the License.
 */
package example;

import de.grobmeier.jjson.stream.JsonReadException;
import example.generated.CdxReader;
import example.generated.SettingsReader;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

public class GeneratedReadersTest {
    @Test
    public void selectsCycloneDxIdentities() {
        var bom = CdxReader.read(bytes("""
                {
                    "bomFormat": "CycloneDX",
                    "metadata": {"component": {"group": "example", "name": "demo", "version": "1"}},
                    "components": [{"name": "lib", "purl": "pkg:maven/example/lib@1",
                                    "description": "Skipped text", "other": {"count": 3}}],
                    "services": [{"name": "unselected"}]
                }
                """));
        assertEquals("demo", bom.metadata().component().name());
        assertEquals(1, bom.components().size());
        assertEquals("pkg:maven/example/lib@1", bom.components().get(0).purl());
        assertThrows(UnsupportedOperationException.class, () -> bom.components().clear());

        var mutableComponents = new ArrayList<>(bom.components());
        var copiedBom = new CdxReader.Bom(bom.metadata(), mutableComponents);
        mutableComponents.clear();
        assertEquals(1, copiedBom.components().size());
        assertNull(CdxReader.read(bytes("{\"metadata\":{\"component\":{}},\"components\":null}")).components());
    }

    @Test
    public void preservesProjectedValuesAcrossOrderEscapesAndSkippedContainers() {
        var expected = CdxReader.read(bytes("""
                {"metadata":{"component":{"name":"démo😀"}},"components":[{"name":"lib"}]}
                """));
        String metadata = "\"meta\\u0064ata\":{\"component\":{\"name\":\"d\\u00e9mo\\ud83d\\ude00\"}}";
        String components = "\"components\":[{\"name\":\"lib\"}]";
        for (String skipped : List.of("null", "false", "0.3e-4", "\"a\\tb\"", "[]", "{}",
                "[[],1,{\"k\":[\"é\",null,true]}]", "{\"a\":{},\"b\":[{},[0]]}")) {
            String extra = "\"other\":" + skipped;
            for (String members : List.of(extra + "," + components + "," + metadata,
                    metadata + "," + extra + "," + components, components + "," + metadata + "," + extra)) {
                assertEquals(members, expected, CdxReader.read(bytes("{\r\n" + members + "\t}")));
            }
        }
        for (String invalid : List.of("[1,]", "01", "1e", "\"\\q\"", "{\"key\":}", "[true false]")) {
            String input = "{" + metadata + ",\"other\":" + invalid + "," + components + "}";
            var error = assertThrows(input, JsonReadException.class, () -> CdxReader.read(bytes(input)));
            assertEquals(JsonReadException.Code.SYNTAX, error.getCode());
            assertTrue(error.getPointer().startsWith("/other"));
        }
    }

    @Test
    public void enforcesSettingsContract() {
        var settings = SettingsReader.read(bytes("{\"label\":\"ab😀c\",\"notes\":null}"));
        assertEquals("ab😀c", settings.label());
        assertNull(settings.notes());
        assertRejected("{}", "Missing required member label");
        assertRejected("{\"label\":\"abc😀d\"}", "Maximum string length exceeded");
        assertRejected("{\"label\":\"demo\",\"extra\":true}", "Unexpected member");
        assertRejected("{\"label\":\"demo\",\"label\":\"next\"}", "Duplicate projected member");
        assertRejected("{\"label\":null}", "Expected");
    }

    @Test
    public void existingContractsKeepTheirNullableAccessors() {
        var absent = SettingsReader.read(bytes("{\"label\":\"ok\"}"));
        var explicit = SettingsReader.read(bytes("""
                {"label":"ok","enabled":null,"notes":null,"rates":null}
                """));
        String notes = absent.notes();
        Boolean enabled = absent.enabled();
        List<BigDecimal> rates = absent.rates();
        assertNull(notes);
        assertNull(enabled);
        assertNull(rates);
        assertEquals(absent, explicit);
        assertRejected("{\"label\":\"ok\",\"enabled\":null,\"enabled\":true}", "Duplicate");
    }

    @Test
    public void readsScalarValuesAndImmutableLists() {
        var value = SettingsReader.read(bytes("""
                {"label":"demo","enabled":true,"count":1.0e2,"price":12.34567890123456789,
                 "flags":[false,true],"ids":[-9223372036854775808,9223372036854775807],
                 "rates":[1.25,null],"tags":["ab😀", "new"],"bom-ref":"root"}
                """));
        assertEquals(Boolean.TRUE, value.enabled());
        assertEquals(Long.valueOf(100), value.count());
        assertEquals(new BigDecimal("12.34567890123456789"), value.price());
        assertEquals(List.of(Long.MIN_VALUE, Long.MAX_VALUE), value.ids());
        assertEquals(List.of(false, true), value.flags());
        assertEquals(new BigDecimal("1.25"), value.rates().get(0));
        assertNull(value.rates().get(1));
        assertThrows(UnsupportedOperationException.class, () -> value.rates().clear());
        assertEquals(List.of("ab😀", "new"), value.tags());
        assertEquals("root", value.bomRef());
        var nullable = SettingsReader.read(bytes("""
                {"label":"ok","enabled":null,"count":null,"price":null,"rates":null,"tags":[]}
                """));
        assertNull(nullable.count());
        assertNull(nullable.enabled());
        assertNull(nullable.price());
        assertNull(nullable.rates());
        assertEquals(List.of(), nullable.tags());
    }

    @Test
    public void matchesOriginalKeysAndEscapedSpellings() {
        var value = SettingsReader.read(bytes("""
                {"label":"ok","bom\\u002dref":"lib","déjà":"oui","":"empty","a\\"b":"quoted"}
                """));
        assertEquals("lib", value.bomRef());
        assertEquals("oui", value.french());
        assertEquals("empty", value.emptyKey());
        assertEquals("quoted", value.quotedKey());
        assertRejected("{\"label\":\"ok\",\"bomRef\":\"lib\"}", "Unexpected member");
        assertRejected("{\"label\":\"ok\",\"bom-ref\":\"1\",\"bom\\u002dref\":\"2\"}", "Duplicate");
        assertRejected("{\"label\":\"ok\",\"déjà\":\"1\",\"d\\u00e9jà\":\"2\"}", "Duplicate");
    }

    @Test
    public void rejectsLossyNumbersAndWrongArrayElements() {
        assertRejected("{\"label\":\"ok\",\"count\":1.1}", "64-bit integer");
        assertRejected("{\"label\":\"ok\",\"count\":9223372036854775808}", "64-bit integer");
        assertRejected("{\"label\":\"ok\",\"count\":-9223372036854775809}", "64-bit integer");
        assertRejected("{\"label\":\"ok\",\"ids\":[1,null]}", "digit");
        assertRejected("{\"label\":\"ok\",\"flags\":[1]}", "boolean");
        assertRejected("{\"label\":\"ok\",\"tags\":[\"abcd\"]}", "Maximum string length");
        assertRejected("{\"label\":\"ok\",\"price\":\"1.0\"}", "digit");
        assertRejected("{\"label\":\"ok\",\"enabled\":\"true\"}", "boolean");
    }

    @Test
    public void enforcesNestedRequiredMembersAndLocalReferences() {
        for (String input : List.of("{}", "{\"metadata\":{}}",
                "{\"metadata\":{\"component\":{\"name\":123}}}",
                "{\"metadata\":{\"component\":{}},\"components\":[{\"name\":123}]}")) {
            assertThrows(JsonReadException.class, () -> CdxReader.read(bytes(input)));
        }
        var document = CdxReader.read(bytes("""
                {"metadata":{"component":{"name":"root","extra":true}},"components":[{"name":"nested"}]}
                """));
        assertEquals("root", document.metadata().component().name());
        assertEquals("nested", document.components().get(0).name());
    }

    @Test
    public void countsDecodedCodePointsAndArrayEntries() {
        assertEquals("a😀", settings("\"title\":\"a\\ud83d\\ude00\"").title());
        assertEquals("a😀b", settings("\"title\":\"a😀b\"").title());
        assertNull(settings("\"title\":null").title());
        assertNull(settings("\"batch\":null").batch());
        assertEquals(1, settings("\"batch\":[null]").batch().size());
        assertEquals(List.of(0L, 2L), settings("\"batch\":[0,2]").batch());
        assertEquals(List.of(), settings("\"none\":[]").none());
        for (String member : List.of("\"title\":\"😀\"", "\"title\":\"abcd\"",
                "\"batch\":[]", "\"batch\":[0,null,1]", "\"batch\":[-1]", "\"batch\":[3]",
                "\"none\":[\"one\"]")) {
            assertThrows(JsonReadException.class, () -> settings(member));
        }
    }

    @Test
    public void comparesBoundsWithoutRounding() {
        assertEquals(Long.valueOf(1), settings("\"units\":1.0").units());
        assertEquals(Long.valueOf(1000), settings("\"units\":1e3").units());
        assertEquals(new BigDecimal("0.1"), settings("\"window\":0.1").window());
        diagnostic("\"window\":-1", "-1", "EXCLUSIVE_MINIMUM", "/window");
        diagnostic("\"window\":0.2", "0.2", "MAXIMUM", "/window");
        assertEquals(new BigDecimal("1.500"), settings("\"margin\":1.500").margin());
        assertEquals(new BigDecimal("0.12345678901234567891"),
                settings("\"margin\":0.12345678901234567891").margin());
        for (String member : List.of("\"units\":0", "\"units\":1001", "\"margin\":0.1234567890123456789",
                "\"margin\":0.12345678901234567889", "\"margin\":1.500000000000000001")) {
            assertThrows(JsonReadException.class, () -> settings(member));
        }
    }

    @Test
    public void preservesScalarTypesAndDecimalScaleWhenCheckingChoices() {
        var result = SettingsReader.read(bytes("""
                {"label":"ok","order-state":"caf\\u00e9","currency":"EUR","version":1e0,
                 "amount":1.000,"verified":true,"codes":[null,1.0,9223372036854775807],
                 "modes":[true,false],"tax":[0.200]}
                """));
        assertEquals("café", result.state());
        assertEquals("a\"b", settings("\"order-state\":\"a\\\"b\"").state());
        assertEquals(Long.valueOf(1), result.version());
        assertEquals(new BigDecimal("1.000"), result.amount());
        assertEquals(new BigDecimal("0.1234567890123456789"),
                settings("\"amount\":0.1234567890123456789").amount());
        assertEquals(Boolean.TRUE, result.verified());
        assertNull(result.codes().get(0));
        assertEquals(Long.valueOf(Long.MAX_VALUE), result.codes().get(2));
        assertEquals(List.of(new BigDecimal("0.200")), result.tax());
        assertEquals(Long.valueOf(Long.MIN_VALUE), settings("\"limit\":-9223372036854775808").limit());
        assertNull(settings("\"limit\":null").limit());
        assertEquals(new BigDecimal("1.500"), settings("\"ratio\":1.500").ratio());
        assertNull(settings("\"reserved\":null").reserved());
        assertNull(settings("\"order-state\":null").state());
        assertNull(settings("\"notes\":null").currency());
    }

    @Test
    public void identifiesFailedScalarRulesAtTheValue() {
        diagnostic("\"order-state\": \"Paid\"", "\"Paid\"", "ENUM", "/order-state");
        diagnostic("\"amount\":1.000000000000000001", "1.000000000000000001", "ENUM", "/amount");
        diagnostic("\"amount\":-1", "-1", "MINIMUM", "/amount");
        diagnostic("\"currency\":null", "null", "CONST", "/currency");
        diagnostic("\"ratio\":null", "null", "CONST", "/ratio");
        diagnostic("\"version\":3", "3", "CONST", "/version");
        diagnostic("\"version\":null", "null", "TYPE", "/version");
        diagnostic("\"verified\":false", "false", "CONST", "/verified");
        diagnostic("\"reserved\":\"set\"", "\"set\"", "CONST", "/reserved");
        diagnostic("\"codes\":[null, 42]", "42", "ENUM", "/codes/1");
        diagnostic("\"modes\":[false,null]", "null", "ENUM", "/modes/1");
        diagnostic("\"tax\":[0.2, 0.21]", "0.21", "CONST", "/tax/1");
        var failure = assertThrows(JsonReadException.class, () -> settings("\"currency\":\"private\""));
        assertFalse(failure.getMessage().contains("private"));
    }

    private static SettingsReader.Settings settings(String property) {
        return SettingsReader.read(bytes("{\"label\":\"ok\"," + property + "}"));
    }

    @Test
    public void locatesNestedTypesUsingOriginalEscapedNames() {
        String input = "{\r\n  \"label\":\"😀\", \"a~\\/b\": [\"é\", 42]}";
        var failure = assertThrows(JsonReadException.class, () -> SettingsReader.read(bytes(input)));
        assertEquals(JsonReadException.Code.TYPE, failure.getCode());
        assertEquals("/a~0~1b/1", failure.getPointer());
        assertEquals("string", failure.getExpectedType());
        assertEquals("number", failure.getActualType());
        assertEquals(bytes(input.substring(0, input.indexOf("42"))).length, failure.getByteOffset());
        assertEquals(2, failure.getLine());
        assertEquals(1 + input.codePointCount(3, input.indexOf("42")), failure.getColumn());
        assertFalse(failure.getMessage().contains("42"));

        String nested = "{\"metadata\":{\"component\":{}},\"components\":[{}, {\"name\":false}]}";
        var item = assertThrows(JsonReadException.class, () -> CdxReader.read(bytes(nested)));
        assertEquals("/components/1/name", item.getPointer());
        assertEquals(nested.indexOf("false"), item.getByteOffset());
        assertEquals("boolean", item.getActualType());
    }

    @Test
    public void locatesBoundsAndMemberErrors() {
        diagnostic("\"batch\":[0,1, 2]", "2]", "MAX_ITEMS", "/batch/2");
        diagnostic("\"batch\":[0,1,]", "]", "SYNTAX", "/batch/2");
        diagnostic("\"batch\":[ ]", "]", "MIN_ITEMS", "/batch");
        diagnostic("\"units\": 0", "0", "MINIMUM", "/units");
        diagnostic("\"margin\": 2.0", "2.0", "MAXIMUM", "/margin");
        diagnostic("\"units\":1001", "1001", "EXCLUSIVE_MAXIMUM", "/units");
        diagnostic("\"margin\":0", "0", "EXCLUSIVE_MINIMUM", "/margin");
        diagnostic("\"title\":\"a\"", "\"a\"", "MIN_LENGTH", "/title");
        diagnostic("\"tags\":[\"test\"]", "\"test\"", "MAX_LENGTH", "/tags/0");
        diagnostic("\"bom-ref\":1", "1", "TYPE", "/bom-ref");
        diagnostic("\"bom-ref\":\"1\",\"bom\\u002dref\":\"2\"", "\"bom\\u002dref\"", "DUPLICATE", "/bom-ref");
        diagnostic("\"other\":null", "\"other\"", "ADDITIONAL_PROPERTY", "/other");
        diagnostic("\"ids\":[1,2.1]", "2.1", "INTEGER_RANGE", "/ids/1");
        diagnostic("\"\":true", "true", "TYPE", "/");
        diagnostic("\"count\":1e+", "}", "SYNTAX", "/count");
        var root = assertThrows(JsonReadException.class, () -> SettingsReader.read(bytes("  []")));
        assertEquals("", root.getPointer());
        assertEquals(2, root.getByteOffset());
        assertEquals("object", root.getExpectedType());
        assertEquals("array", root.getActualType());
        var missing = assertThrows(JsonReadException.class, () -> CdxReader.read(bytes("{\"metadata\":{ }}")));
        assertEquals("/metadata/component", missing.getPointer());
        assertEquals(14, missing.getByteOffset());
        assertEquals(JsonReadException.Code.REQUIRED, missing.getCode());
    }

    private static void diagnostic(String property, String token, String code, String pointer) {
        String input = "{\"label\":\"ok\"," + property + "}";
        var failure = assertThrows(JsonReadException.class, () -> SettingsReader.read(bytes(input)));
        assertEquals(property, code, failure.getCode().name());
        assertEquals(property, pointer, failure.getPointer());
        assertEquals(property, input.indexOf(token), failure.getByteOffset());
    }

    private static void assertRejected(String input, String message) {
        var failure = assertThrows(JsonReadException.class, () -> SettingsReader.read(bytes(input)));
        assertTrue(failure.getMessage(), failure.getMessage().contains(message));
        assertTrue(failure.getByteOffset() >= 0);
    }

    private static byte[] bytes(String value) {
        return value.getBytes(StandardCharsets.UTF_8);
    }
}
