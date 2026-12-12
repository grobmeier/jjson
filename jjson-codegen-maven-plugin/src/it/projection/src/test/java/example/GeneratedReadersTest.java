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
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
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

    private static void assertRejected(String input, String message) {
        var failure = assertThrows(JsonReadException.class, () -> SettingsReader.read(bytes(input)));
        assertTrue(failure.getMessage(), failure.getMessage().contains(message));
        assertTrue(failure.getByteOffset() >= 0);
    }

    private static byte[] bytes(String value) {
        return value.getBytes(StandardCharsets.UTF_8);
    }
}
