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

import de.grobmeier.jjson.stream.JsonReadException.Code;
import de.grobmeier.jjson.stream.JsonReadLimits;
import example.generated.ContactsReader;
import example.generated.InventoryReader;
import example.generated.ScoresReader;
import example.generated.SettingsReader;
import example.generated.VersionsReader;
import org.junit.Test;

import static example.ReaderAssertions.bytes;
import static example.ReaderAssertions.rejected;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

public class ReadLimitsTest {
    @Test
    public void validatesLimitsAndKeepsThemLocalToOneRead() {
        assertEquals(new JsonReadLimits(128, Integer.MAX_VALUE, Integer.MAX_VALUE), JsonReadLimits.DEFAULT);
        assertThrows(IllegalArgumentException.class, () -> new JsonReadLimits(0, 1, 1));
        assertThrows(IllegalArgumentException.class, () -> new JsonReadLimits(129, 1, 1));
        assertThrows(IllegalArgumentException.class, () -> new JsonReadLimits(1, -1, 1));
        assertThrows(IllegalArgumentException.class, () -> new JsonReadLimits(1, 1, -1));
        assertThrows(NullPointerException.class, () -> ScoresReader.read(bytes("[]"), null));

        String input = "[0,5]";
        var one = new JsonReadLimits(1, 0, 1);
        var expected = ScoresReader.read(bytes(input));
        rejected(b -> ScoresReader.read(b, one), input, Code.MAX_ITEMS, "/1");
        assertEquals(expected, ScoresReader.read(bytes(input)));
        assertEquals(expected, ScoresReader.read(bytes(input), JsonReadLimits.DEFAULT));
        assertNull(ContactsReader.read(bytes("null"), one));
    }

    @Test
    public void countsRootArraysRecordsAndMapsAsContainers() {
        var two = new JsonReadLimits(2, 20, 2);
        String input = "[{\"address\": {\"city\":\"Kiel\"}}]";
        assertTrue(ContactsReader.read(bytes("[{\"address\":null}]"), two).get(0).address().isNull());
        var depth = rejected(b -> ContactsReader.read(b, two), input, Code.DEPTH, "/0/address");
        assertEquals(input.lastIndexOf('{'), depth.getByteOffset());
        assertEquals(ContactsReader.read(bytes(input)), ContactsReader.read(bytes(input), new JsonReadLimits(3, 20, 2)));
        rejected(b -> InventoryReader.read(b, two), "{\"counts\":[{}]}", Code.DEPTH, "/counts/0");
        rejected(b -> InventoryReader.read(b, two), "{\"by-name\":{\"a\":{\"version\":\"1\"}}}",
                Code.DEPTH, "/by-name/a");
        assertTrue(InventoryReader.read(bytes("{\"labels\":{\"a\":null}}"), two).labels().containsKey("a"));
    }

    @Test
    public void countsDecodedCharactersInValuesAndKeys() {
        var one = new JsonReadLimits(1, 1, 0);
        for (String token : new String[] {"x", "é", "漢", "😀", "\\ud83d\\uDE00", "\\\\", "\\n", "\\u0000"}) {
            String input = "{\"" + token + "\":\"" + token + "\"}";
            assertEquals(VersionsReader.read(bytes(input)), VersionsReader.read(bytes(input), one));
        }
        for (String token : new String[] {"ab", "e\\u0301", "😀é", "\\ud83d\\ude00x", "\\t\\n", "\\\\n"}) {
            String input = "{\"é\":\"" + token + "\"}";
            var error = rejected(b -> VersionsReader.read(b, one), input, Code.MAX_LENGTH, "/é");
            assertEquals(bytes("{\"é\":").length, error.getByteOffset());
            rejected(b -> VersionsReader.read(b, one), "{\"" + token + "\":\"x\"}", Code.MAX_LENGTH, "");
        }
        String rawPair = "{\"a\":\"😀\"}";
        assertEquals("😀", VersionsReader.read(bytes(rawPair), one).get("a"));
        var zero = new JsonReadLimits(1, 0, 0);
        assertTrue(VersionsReader.read(bytes("{}"), zero).isEmpty());
        rejected(b -> VersionsReader.read(b, zero), "{\"\":\"\"}", Code.MIN_LENGTH, "/");
        rejected(b -> VersionsReader.read(b, zero), "{\"\":\"a\"}", Code.MAX_LENGTH, "/");
    }

    @Test
    public void reportsTheParentOfAnOversizedKeyAndKeepsStricterSchemaBounds() {
        var limits = new JsonReadLimits(4, 6, 5);
        var key = rejected(b -> SettingsReader.read(b, limits), "{\"enabled\":true,\"label\":\"a\"}",
                Code.MAX_LENGTH, "");
        assertEquals(1, key.getByteOffset());
        String input = "{\"labels\":{\n  \"toolong\":null}}";
        var nested = rejected(b -> InventoryReader.read(b, limits), input, Code.MAX_LENGTH, "/labels");
        assertEquals(input.indexOf("\"toolong\""), nested.getByteOffset());
        assertEquals(2, nested.getLine());
        assertEquals(3, nested.getColumn());
        rejected(b -> SettingsReader.read(b, limits), "{\"label\":\"12345\"}", Code.MAX_LENGTH, "/label");
        rejected(b -> SettingsReader.read(b, limits), "{\"label\":\"ok\",\"notes\":\"1234567\"}",
                Code.MAX_LENGTH, "/notes");
        rejected(b -> ScoresReader.read(b, limits), "[0,5,10,5]", Code.MAX_ITEMS, "/3");
    }

    @Test
    public void countsNullItemsAndChecksTheLimitBeforeReadingAnItem() {
        var zero = new JsonReadLimits(2, 8, 0);
        assertTrue(ContactsReader.read(bytes("[]"), zero).isEmpty());
        rejected(b -> ContactsReader.read(b, zero), "[null]", Code.MAX_ITEMS, "/0");
        rejected(b -> ScoresReader.read(b, zero), "[]", Code.MIN_ITEMS, "");
        var one = new JsonReadLimits(2, 8, 1);
        assertNull(ContactsReader.read(bytes("[null]"), one).get(0));
        var error = rejected(b -> ContactsReader.read(b, one), "[null, 42]", Code.MAX_ITEMS, "/1");
        assertEquals(7, error.getByteOffset());
        rejected(b -> ScoresReader.read(b, one), "[5,]", Code.SYNTAX, "/1");
        rejected(b -> SettingsReader.read(b, one), "{\"label\":\"a\",\"rates\":[null,0]}",
                Code.MAX_ITEMS, "/rates/1");
    }

    @Test
    public void enforcesLimitsWithinSkippedValuesAndResetsSiblingArrayCounts() {
        var limits = new JsonReadLimits(4, 7, 2);
        String nested = "[{\"address\":null,\"other\":%s}]";
        var one = new JsonReadLimits(4, 7, 1);
        rejected(b -> ContactsReader.read(b, one), nested.formatted("[0,1]"), Code.MAX_ITEMS, "/0/other/1");
        rejected(b -> ContactsReader.read(b, one), nested.formatted("[0,]"), Code.SYNTAX, "/0/other/1");
        String valid = "[{\"address\":null,\"other\":[[0,1],[2,3]],\"next\":[null,0]}]";
        assertEquals(ContactsReader.read(bytes(valid)), ContactsReader.read(bytes(valid), limits));
        rejected(b -> ContactsReader.read(b, limits), nested.formatted("[[0,1,2]]"), Code.MAX_ITEMS, "/0/other/0/2");
        rejected(b -> ContactsReader.read(b, limits), nested.formatted("[[],[],[]]"), Code.MAX_ITEMS, "/0/other/2");
        rejected(b -> ContactsReader.read(b, limits), nested.formatted("[{\"x\":[]}]"), Code.DEPTH, "/0/other/0/x");
        rejected(b -> ContactsReader.read(b, limits), nested.formatted("{\"abcdefgh\":1}"), Code.MAX_LENGTH, "/0/other");
        rejected(b -> ContactsReader.read(b, limits), nested.formatted("[\"1234567\\u0038\"]"),
                Code.MAX_LENGTH, "/0/other/0");
    }
}
