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

    private static void assertRejected(String input, String message) {
        var failure = assertThrows(JsonReadException.class, () -> SettingsReader.read(bytes(input)));
        assertTrue(failure.getMessage(), failure.getMessage().contains(message));
        assertTrue(failure.getByteOffset() >= 0);
    }

    private static byte[] bytes(String value) {
        return value.getBytes(StandardCharsets.UTF_8);
    }
}
