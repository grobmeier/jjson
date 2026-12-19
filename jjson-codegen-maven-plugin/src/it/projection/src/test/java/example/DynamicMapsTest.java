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

import de.grobmeier.jjson.stream.JsonField;
import de.grobmeier.jjson.stream.JsonReadException.Code;
import example.generated.InventoryReader;
import example.generated.InventoryReader.PackageInfo;
import example.generated.PricesReader;
import example.generated.VersionsReader;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.Test;

import static example.ReaderAssertions.bytes;
import static example.ReaderAssertions.rejected;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

public class DynamicMapsTest {
    @Test
    public void preservesDecodedKeysAndInputOrderInImmutableRootMaps() {
        assertNull(VersionsReader.read(bytes(" null ")));
        var empty = VersionsReader.read(bytes("{}"));
        assertTrue(empty.isEmpty());
        assertThrows(UnsupportedOperationException.class, () -> empty.put("a", "1"));
        Map<String, String> versions = VersionsReader.read(bytes("""
                {"工具":"1","@scope\\/lib":"2","":"3","a\\u007eb":"4"}
                """));
        assertEquals(List.of("工具", "@scope/lib", "", "a~b"), List.copyOf(versions.keySet()));
        assertEquals("2", versions.get("@scope/lib"));
        assertThrows(UnsupportedOperationException.class, () -> versions.remove(""));
        assertThrows(UnsupportedOperationException.class,
                () -> versions.entrySet().iterator().next().setValue("5"));
    }

    @Test
    public void distinguishesMissingMapsNullMapsAndNullValues() {
        assertFalse(InventoryReader.read(bytes("{}")).byName().isPresent());
        assertTrue(InventoryReader.read(bytes("{\"by-name\":null}")).byName().isNull());
        var inventory = InventoryReader.read(bytes("""
                {"by-name":{"lib":{"version":"1.0"},"removed":null},"labels":{"lib":"beta","removed":null}}
                """));
        JsonField<Map<String, PackageInfo>> field = inventory.byName();
        assertTrue(field.isPresent());
        assertEquals("1.0", field.value().get("lib").version());
        assertTrue(field.value().containsKey("removed"));
        assertNull(field.value().get("removed"));
        assertFalse(field.value().containsKey("absent"));
        assertThrows(UnsupportedOperationException.class, field.value()::clear);
        assertEquals("beta", inventory.labels().get("lib"));
        assertTrue(inventory.labels().containsKey("removed"));
        assertNull(inventory.labels().get("removed"));
        assertThrows(UnsupportedOperationException.class, inventory.labels()::clear);
    }

    @Test
    public void rejectsDuplicateDecodedKeysEvenAfterNull() {
        String input = "{\"labels\":{\"é/~\":null,\"\\u00e9\\/~\":\"stable\"}}";
        var error = rejected(InventoryReader::read, input, Code.DUPLICATE, "/labels/é~1~0");
        assertEquals(bytes(input.substring(0, input.indexOf(",") + 1)).length, error.getByteOffset());
        rejected(VersionsReader::read, "{\"\":\"a\",\"\":\"b\"}", Code.DUPLICATE, "/");
        rejected(InventoryReader::read, "{\"by-name\":{\"a\":null,\"a\":{}}}", Code.DUPLICATE, "/by-name/a");
    }

    @Test
    public void validatesValuesAndLocatesNestedFailures() {
        rejected(VersionsReader::read, "{\"a/b~c\":\"\"}", Code.MIN_LENGTH, "/a~1b~0c");
        rejected(VersionsReader::read, "{\"a\":null}", Code.TYPE, "/a");
        rejected(InventoryReader::read, "{\"labels\":{\"a\":\"dev\"}}", Code.ENUM, "/labels/a");
        rejected(InventoryReader::read, "{\"by-name\":{\"a/b\":{}}}", Code.REQUIRED, "/by-name/a~1b/version");
        rejected(InventoryReader::read, "{\"by-name\":{\"a\":{\"version\":1}}}", Code.TYPE, "/by-name/a/version");
        rejected(InventoryReader::read, "{\"counts\":[null,{\"a\":-1}]}", Code.MINIMUM, "/counts/1/a");
        rejected(InventoryReader::read, "{\"other\":{}}", Code.ADDITIONAL_PROPERTY, "/other");
    }

    @Test
    public void requiresACompleteMapDocument() {
        rejected(VersionsReader::read, "[]", Code.TYPE, "");
        rejected(VersionsReader::read, "null {}", Code.SYNTAX, "");
        rejected(VersionsReader::read, "{} {}", Code.SYNTAX, "");
        rejected(VersionsReader::read, "{\"a\":\"b\",}", Code.SYNTAX, "");
        rejected(VersionsReader::read, "{false:1}", Code.SYNTAX, "");
    }

    @Test
    public void freezesMapItemsInRootAndPropertyArrays() {
        List<Map<String, BigDecimal>> prices = PricesReader.read(bytes("[{}, {\"a\":1.30}]"));
        assertEquals(new BigDecimal("1.30"), prices.get(1).get("a"));
        assertThrows(UnsupportedOperationException.class, prices::clear);
        assertThrows(UnsupportedOperationException.class, prices.get(1)::clear);
        rejected(PricesReader::read, "[{\"a\":-1}]", Code.MINIMUM, "/0/a");
        rejected(PricesReader::read, "[null]", Code.TYPE, "/0");

        List<Map<String, Long>> counts = InventoryReader.read(bytes("{\"counts\":[null,{\"lib\":2}]}")).counts();
        assertNull(counts.get(0));
        assertEquals(Long.valueOf(2), counts.get(1).get("lib"));
        assertThrows(UnsupportedOperationException.class, counts::clear);
        assertThrows(UnsupportedOperationException.class, counts.get(1)::clear);
    }

    @Test
    public void copiesMutableMapsInRecordConstructors() {
        var packages = new LinkedHashMap<String, PackageInfo>();
        packages.put("lib", new PackageInfo("1.0"));
        var labels = new LinkedHashMap<String, String>();
        labels.put("lib", null);
        var counts = new LinkedHashMap<>(Map.of("lib", 2L));
        var items = new ArrayList<Map<String, Long>>();
        items.add(counts);
        var inventory = new InventoryReader.Inventory(new JsonField<>(true, packages), labels, items);
        packages.clear();
        labels.clear();
        counts.clear();
        items.clear();
        assertEquals("1.0", inventory.byName().value().get("lib").version());
        assertTrue(inventory.labels().containsKey("lib"));
        assertEquals(List.of(Map.of("lib", 2L)), inventory.counts());
    }
}
