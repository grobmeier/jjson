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
import de.grobmeier.jjson.stream.JsonReadException;
import de.grobmeier.jjson.stream.JsonReadException.Code;
import example.generated.ContactsReader;
import example.generated.PatchReader;
import example.generated.ScoresReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

public class DocumentShapesTest {
    @Test
    public void distinguishesMissingNullAndValueOnlyForSelectedProperties() {
        var missing = PatchReader.read(bytes("{}"));
        JsonField<String> field = missing.displayName();
        assertFalse(field.isPresent());
        assertFalse(field.isNull());
        assertNull(field.value());
        assertFalse(missing.owner().isPresent());
        assertFalse(missing.tags().isPresent());
        assertFalse(missing.active().isPresent());
        assertNull(missing.notes());

        var cleared = PatchReader.read(bytes("""
                {"display-name":null,"owner":null,"tags":null,"notes":null}
                """));
        assertTrue(cleared.displayName().isPresent());
        assertTrue(cleared.displayName().isNull());
        assertNull(cleared.displayName().value());
        assertTrue(cleared.owner().isNull());
        assertTrue(cleared.tags().isNull());
        assertNull(cleared.notes());

        var patch = PatchReader.read(bytes("""
                {"display\\u002dname":"Ada","owner":{"id":7},"tags":["red",null],"active":true,"notes":"ok"}
                """));
        assertTrue(patch.displayName().isPresent());
        assertFalse(patch.displayName().isNull());
        assertEquals("Ada", patch.displayName().value());
        assertEquals(Long.valueOf(7), patch.owner().value().id());
        assertEquals(Boolean.TRUE, patch.active().value());
        assertEquals("ok", patch.notes());
        List<String> tags = patch.tags().value();
        assertEquals("red", tags.get(0));
        assertNull(tags.get(1));
        assertThrows(UnsupportedOperationException.class, () -> tags.add("blue"));
    }

    @Test
    public void protectsPresenceAndListInvariantsForJavaCallers() {
        var empty = PatchReader.read(bytes("{}"));
        var tags = new ArrayList<>(List.of("red"));
        var patch = new PatchReader.Patch(empty.displayName(), empty.owner(), new JsonField<>(true, tags),
                empty.active(), null);
        tags.clear();
        assertEquals(List.of("red"), patch.tags().value());
        assertThrows(UnsupportedOperationException.class, () -> patch.tags().value().clear());
        assertThrows(NullPointerException.class,
                () -> new PatchReader.Patch(null, empty.owner(), empty.tags(), empty.active(), null));
        assertThrows(IllegalArgumentException.class, () -> new JsonField<>(false, "unexpected"));
    }

    @Test
    public void stillValidatesPresentProperties() {
        rejected(PatchReader::read, "{\"display-name\":null,\"display\\u002dname\":\"Ada\"}",
                Code.DUPLICATE, "/display-name");
        rejected(PatchReader::read, "{\"display-name\":\"\"}", Code.MIN_LENGTH, "/display-name");
        rejected(PatchReader::read, "{\"owner\":{}}", Code.REQUIRED, "/owner/id");
        rejected(PatchReader::read, "{\"owner\":{\"id\":0}}", Code.MINIMUM, "/owner/id");
        rejected(PatchReader::read, "{\"owner\":[]}", Code.TYPE, "/owner");
        rejected(PatchReader::read, "{\"tags\":[null,\"green\"]}", Code.ENUM, "/tags/1");
        rejected(PatchReader::read, "{\"active\":null}", Code.TYPE, "/active");
        rejected(PatchReader::read, "{\"active\":false}", Code.CONST, "/active");
    }

    @Test
    public void readsNullableObjectsAndReferencesInRootArrays() {
        var empty = ContactsReader.read(bytes("[]"));
        assertTrue(empty.isEmpty());
        assertThrows(UnsupportedOperationException.class, () -> empty.add(null));
        List<ContactsReader.Contact> contacts = ContactsReader.read(bytes("""
                [null,{"address":null},{"address":{"city":"Berlin"},"previous":null,
                 "alternates":[null,{"city":"Bonn"}]}]
                """));
        assertNull(contacts.get(0));
        assertTrue(contacts.get(1).address().isNull());
        var contact = contacts.get(2);
        assertEquals("Berlin", contact.address().value().city());
        assertNull(contact.previous());
        assertNull(contact.alternates().get(0));
        assertEquals("Bonn", contact.alternates().get(1).city());
        assertThrows(UnsupportedOperationException.class, contacts::clear);
        assertThrows(UnsupportedOperationException.class, contact.alternates()::clear);
    }

    @Test
    public void reportsMissingMembersOnlyInsideNonNullObjects() {
        String input = "[null,{}]";
        var error = rejected(ContactsReader::read, input, Code.REQUIRED, "/1/address");
        assertEquals(input.indexOf('}'), error.getByteOffset());
        rejected(ContactsReader::read, "[{\"address\":{}}]", Code.REQUIRED, "/0/address/city");
        rejected(ContactsReader::read, "[{\"address\":null,\"alternates\":[null,{}]}]",
                Code.REQUIRED, "/0/alternates/1/city");
        rejected(ContactsReader::read, "[null,1]", Code.TYPE, "/1");
    }

    @Test
    public void validatesScalarRootArraysAndReportsIndexedErrors() {
        List<Long> scores = ScoresReader.read(bytes("[0,5.0,10]"));
        assertEquals(List.of(0L, 5L, 10L), scores);
        assertThrows(UnsupportedOperationException.class, () -> scores.set(0, 5L));
        assertEquals(1, rejected(ScoresReader::read, "[]", Code.MIN_ITEMS, "").getByteOffset());
        String input = "[0,5,10, 5]";
        assertEquals(input.lastIndexOf('5'),
                rejected(ScoresReader::read, input, Code.MAX_ITEMS, "/3").getByteOffset());
        rejected(ScoresReader::read, "[0,2]", Code.ENUM, "/1");
        rejected(ScoresReader::read, "[-1]", Code.MINIMUM, "/0");
        rejected(ScoresReader::read, "[0,null]", Code.TYPE, "/1");
    }

    @Test
    public void acceptsOnlyTheDeclaredRootAndConsumesTheWholeDocument() {
        assertNull(PatchReader.read(bytes(" null ")));
        assertNull(ContactsReader.read(bytes("null")));
        rejected(ScoresReader::read, "null", Code.TYPE, "");
        rejected(ScoresReader::read, "{}", Code.TYPE, "");
        rejected(PatchReader::read, "[]", Code.TYPE, "");
        rejected(PatchReader::read, "null {}", Code.SYNTAX, "");
        rejected(ContactsReader::read, "null []", Code.SYNTAX, "");
        rejected(ScoresReader::read, "[5] []", Code.SYNTAX, "");
    }

    private static JsonReadException rejected(Function<byte[], ?> read, String input, Code code, String pointer) {
        var failure = assertThrows(JsonReadException.class, () -> read.apply(bytes(input)));
        assertEquals(input, code, failure.getCode());
        assertEquals(input, pointer, failure.getPointer());
        return failure;
    }

    private static byte[] bytes(String input) {
        return input.getBytes(StandardCharsets.UTF_8);
    }
}
