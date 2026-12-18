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
package de.grobmeier.jjson.codegen;

import com.fasterxml.jackson.core.JsonFactory;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.JsonToken;
import de.grobmeier.jjson.stream.JsonCursor;
import de.grobmeier.jjson.stream.JsonReadException;
import de.grobmeier.jjson.stream.JsonReadLimits;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.Random;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;

/** Compare the syntax shared by generated readers and the build-time JSON parser. */
public class JsonConformanceTest {
    private static final JsonFactory JACKSON = new JsonFactory();

    private static final class Cursor extends JsonCursor {
        Cursor(byte[] bytes) {
            super(bytes);
        }

        Cursor(byte[] bytes, int maxLength) {
            super(bytes, new JsonReadLimits(1, maxLength, 0));
        }

        void document() {
            skipValue(0);
            finish();
        }

        String string() {
            String result = readString();
            finish();
            return result;
        }

        BigDecimal decimal() {
            BigDecimal result = readDecimal();
            finish();
            return result;
        }
    }

    @Test
    public void consumesExactlyOneJsonValue() throws IOException {
        for (String valid : new String[] {
                " \r\n\ttrue ", "false", "null", "-0", "0.001", "-123.45e+6", "1E-2",
                "\"\\b\\f\\n\\r\\t\\/\\\\\\\"\"", "[]", "{}", "[{},[],null]",
                "{\"\":1,\"a/b\":[\"é\",true,{\"x\":null}]}"}) {
            compare(valid, true);
        }
        for (String invalid : new String[] {
                "", " \t", "null true", "{}[]", "[1,]", "[,1]", "[1 2]", "[}", "{]",
                "{a:1}", "{\"a\" 1}", "{\"a\":}", "{\"a\":1,}", "/*comment*/1",
                "True", "nul", "falsex", "--1", "+1", "01", "-01", ".1", "1.", "1e", "1E-",
                "NaN", "Infinity", "\"\\q\"", "\"\\u12xz\"", "\"\\u012\"", "\"unfinished",
                "\"a\nb\"", "\fnull", "true\u00a0"}) {
            compare(invalid, false);
        }
    }

    private static void compare(String input, boolean valid) throws IOException {
        byte[] bytes = input.getBytes(StandardCharsets.UTF_8);
        boolean accepted;
        try (var parser = JACKSON.createParser(bytes)) {
            JsonToken first = parser.nextToken();
            if (first == JsonToken.VALUE_STRING) {
                parser.getText();
            }
            parser.skipChildren();
            accepted = first != null && parser.nextToken() == null;
        } catch (JsonProcessingException malformed) {
            accepted = false;
        }
        assertEquals(input, valid, accepted);
        var cursor = new Cursor(bytes);
        if (valid) {
            cursor.document();
        } else {
            var failure = assertThrows(input, JsonReadException.class, cursor::document);
            assertEquals(input, JsonReadException.Code.SYNTAX, failure.getCode());
        }
    }

    @Test
    public void roundTripsUtf8AndEscapedStringsAcrossCharacterBoundaries() throws IOException {
        int[] alphabet = {0, 1, '\t', '\n', '"', '\\', '/', 31, 32, 126, 127, 128, 0x7ff, 0x800,
                0x301, 0xd7ff, 0xe000, 0xffff, 0x10000, 0x1f603, 0x10ffff};
        var random = new Random(4711);
        for (int length = 0; length < 128; length++) {
            var text = new StringBuilder();
            for (int i = 0; i < length; i++) {
                text.appendCodePoint(alphabet[random.nextInt(alphabet.length)]);
            }
            String expected = text.toString();
            for (boolean escape : new boolean[] {false, true}) {
                var out = new ByteArrayOutputStream();
                try (var writer = JACKSON.createGenerator(out)) {
                    if (escape) {
                        writer.setHighestNonEscapedChar(127);
                    }
                    writer.writeString(expected);
                }
                byte[] bytes = out.toByteArray();
                assertEquals(expected, new Cursor(bytes).string());
                new Cursor(bytes).document();
                int count = expected.codePointCount(0, expected.length());
                assertEquals(expected, new Cursor(bytes, count).string());
                new Cursor(bytes, count).document();
                if (count > 0) {
                    var selected = assertThrows(JsonReadException.class, new Cursor(bytes, count - 1)::string);
                    var skipped = assertThrows(JsonReadException.class, new Cursor(bytes, count - 1)::document);
                    assertEquals(JsonReadException.Code.MAX_LENGTH, selected.getCode());
                    assertEquals(selected.getCode(), skipped.getCode());
                    assertEquals(0, skipped.getByteOffset());
                }
            }
        }
    }

    @Test
    public void comparesExactDecimalsAcrossScales() throws IOException {
        var random = new Random(173);
        for (int i = 0; i < 256; i++) {
            var value = BigDecimal.valueOf(random.nextLong(), random.nextInt(61) - 30);
            byte[] bytes = value.toString().getBytes(StandardCharsets.UTF_8);
            try (var parser = JACKSON.createParser(bytes)) {
                parser.nextToken();
                assertEquals(value, parser.getDecimalValue());
                assertEquals(parser.getDecimalValue(), new Cursor(bytes).decimal());
                assertNull(parser.nextToken());
            }
        }
    }
}
