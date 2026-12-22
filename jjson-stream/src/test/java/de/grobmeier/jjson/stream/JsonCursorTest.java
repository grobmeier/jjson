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
package de.grobmeier.jjson.stream;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.io.ObjectStreamClass;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;

public class JsonCursorTest {
    private static final class Cursor extends JsonCursor {
        Cursor(String source) {
            super(source.getBytes(StandardCharsets.UTF_8));
        }
    }

    @Test
    public void int32RequiresIntegerTokensWhileLongAcceptsExactValues() {
        for (String token : new String[] {"2.0", "2e0", "2E+0", "20e-1"}) {
            var mismatch = assertThrows(JsonReadException.class, () -> new Cursor("  " + token).readInt32());
            assertEquals(JsonReadException.Code.TYPE, mismatch.getCode());
            assertEquals("integer", mismatch.getExpectedType());
            assertEquals("number", mismatch.getActualType());
            assertEquals(2, mismatch.getByteOffset());
            assertEquals(2L, new Cursor(token).readInteger());
        }
        for (String input : new String[] {"-", "2.", "2e", "2e+", "01", "-01"}) {
            var bad = assertThrows(JsonReadException.class, () -> new Cursor(input).readInt32());
            assertEquals(JsonReadException.Code.SYNTAX, bad.getCode());
        }
    }

    @Test
    public void int32ReportsOverflowAtTokenStart() {
        for (int n : new int[] {Integer.MIN_VALUE, -1, 0, 1, Integer.MAX_VALUE}) {
            var cursor = new Cursor(" " + n + " ");
            assertEquals(n, cursor.readInt32());
            cursor.finish();
        }
        for (String input : new String[] {"2147483648", "-2147483649", "-21474836480", "18446744073709551616"}) {
            var error = assertThrows(JsonReadException.class, () -> new Cursor(" " + input).readInt32());
            assertEquals(JsonReadException.Code.INTEGER_RANGE, error.getCode());
            assertEquals(1, error.getByteOffset());
        }
    }

    @Test
    public void readsAsciiEscapesAndUtf8AcrossBlockPositions() {
        for (int offset = 0; offset < Long.BYTES; offset++) {
            String prefix = "a".repeat(16 + offset);
            var cursor = new Cursor("\"" + prefix + "\\\"\\\\é😀z\"");
            assertEquals(prefix + "\"\\é😀z", cursor.readString());
            cursor.finish();
        }
    }

    @Test
    public void stopsAtTheFirstSpecialByteInEachWord() {
        for (int offset = 0; offset < Long.BYTES; offset++) {
            String prefix = "#]a".repeat(8) + "b".repeat(offset);
            for (String text : new String[] {"", "é", "漢", "😀", "😀é"}) {
                var cursor = new Cursor("\"" + prefix + text + "\",\"next field\"");
                assertEquals(prefix + text, cursor.readString());
                cursor.expect(',');
                assertEquals("next field", cursor.readString());
                cursor.finish();
            }
            var escaped = new Cursor("\"" + prefix + "\\u00e9\\t\\\"more text\"");
            assertEquals(prefix + "é\t\"more text", escaped.readString());
            escaped.finish();
            var control = new Cursor("\"" + prefix + "\tmore text\"");
            var failure = assertThrows(JsonReadException.class, control::readString);
            assertEquals(prefix.length() + 1, failure.getByteOffset());
        }
    }

    @Test
    public void selectedStringsKeepTheirValuesAcrossEqualLengthsAndEscapes() {
        var cursor = new Cursor("");
        var values = new java.util.ArrayList<String>();
        String[] tokens = {"", "x", "é", "x", "\\u0078", "xy", "😀", "\\ud83d\\ude00", "xy",
                "abcde123", "abcde124", "zbcde124", "zbcde124", "z\\u0062cde124",
                "abcdefghijklmnop", "abcdefghijklmnopq", "abcdefghijklmnop"};
        byte[] buffer = new byte[64];
        for (String token : tokens) {
            byte[] data = ("\"" + token + "\"").getBytes(StandardCharsets.UTF_8);
            System.arraycopy(data, 0, buffer, 0, data.length);
            cursor.useItem(buffer, 0, data.length, true);
            values.add(cursor.readString());
            cursor.finish();
        }
        assertEquals(java.util.List.of("", "x", "é", "x", "x", "xy", "😀", "😀", "xy",
                "abcde123", "abcde124", "zbcde124", "zbcde124", "zbcde124",
                "abcdefghijklmnop", "abcdefghijklmnopq", "abcdefghijklmnop"), values);
    }

    @Test
    public void selectedStringsWithTheSameLengthCanChangeInEveryItem() {
        var cursor = new Cursor("");
        for (int length : new int[] {1, 8, 15, 16, 17}) {
            String prefix = "a".repeat(length - 1);
            String first = prefix + "x";
            String next = prefix + "z";
            byte[] data = ("\"" + first + "\",\"" + next + "\",\"" + next + "\",\"" + first + "\"")
                    .getBytes(StandardCharsets.UTF_8);
            cursor.useItem(data, 0, data.length, true);
            assertEquals(first, cursor.readString());
            cursor.expect(',');
            assertEquals(next, cursor.readString());
            cursor.expect(',');
            assertEquals(next, cursor.readString());
            cursor.expect(',');
            assertEquals(first, cursor.readString());
            cursor.finish();
        }
    }

    @Test
    public void repeatedStringsStillCheckTheCurrentLengthBounds() {
        var cursor = new Cursor("");
        byte[] source = "\"a😀\"".getBytes(StandardCharsets.UTF_8);
        cursor.useItem(source, 0, source.length, true);
        assertEquals("a😀", cursor.readSizedString(2, 2));
        cursor.useItem(source, 0, source.length, true);
        assertThrows(java.nio.BufferUnderflowException.class, () -> cursor.readSizedString(0, 1));
        cursor.useItem(source, 0, source.length, false);
        assertEquals(JsonReadException.Code.MAX_LENGTH,
                assertThrows(JsonReadException.class, () -> cursor.readSizedString(0, 1)).getCode());
        cursor.useItem(source, 0, source.length, false);
        assertEquals(JsonReadException.Code.MIN_LENGTH,
                assertThrows(JsonReadException.class, () -> cursor.readSizedString(3, 5)).getCode());
    }

    @Test
    public void decodesMixedStringsAndKeepsEarlierResultsIndependent() {
        String prefix = "A".repeat(257);
        String encoded = prefix + "é\\t東京\\uD83C\\udf4e🍎\\\"\\\\\\/\\b\\f\\n\\r\\u0000";
        String expected = prefix + "é\t東京🍎🍎\"\\/\b\f\n\r\0";
        var cursor = new Cursor("\"" + encoded + "\",\"" + "漢🍎\\u007f".repeat(300)
                + "\",\"A\",\"\\ud800x\\udc00\"");
        String first = cursor.readString();
        cursor.expect(',');
        assertEquals("漢🍎\u007f".repeat(300), cursor.decodeString(cursor.scanString()));
        cursor.expect(',');
        assertEquals("A", cursor.readString());
        cursor.expect(',');
        assertEquals("\ud800x\udc00", cursor.readString());
        cursor.finish();
        assertEquals(expected, first);
    }

    @Test
    public void decodesUtf8BoundariesAndCountsEscapedPairsInSkippedStrings() {
        String text = "\u007f\u0080\u07ff\u0800\ud7ff\ue000\uffff"
                + Character.toString(0x10000) + Character.toString(0x10ffff);
        var cursor = new Cursor("\"" + text + "\"");
        assertEquals(text, cursor.readSizedString(9, 9));
        cursor.finish();

        var limits = new JsonReadLimits(1, 1, 1);
        for (String token : new String[] {"🍎", "\\ud83c\\udf4e"}) {
            byte[] input = ("\"" + token + "\"").getBytes(StandardCharsets.UTF_8);
            var selected = new JsonCursor(input, limits) {};
            var skipped = new JsonCursor(input, limits) {};
            assertEquals("🍎", selected.readString());
            skipped.skipValue(0);
            skipped.finish();
        }
        for (String token : new String[] {"\\ud83c\\udf4eé", "\\ud83c\\n\\udf4e", "\\ud83c🍎\\udf4e"}) {
            byte[] input = ("\"" + token + "\"").getBytes(StandardCharsets.UTF_8);
            var selected = new JsonCursor(input, limits) {};
            var skipped = new JsonCursor(input, limits) {};
            assertEquals(JsonReadException.Code.MAX_LENGTH,
                    assertThrows(JsonReadException.class, selected::readString).getCode());
            assertEquals(JsonReadException.Code.MAX_LENGTH,
                    assertThrows(JsonReadException.class, () -> skipped.skipValue(0)).getCode());
        }
    }

    @Test
    public void reportsMalformedEscapesEvenAfterExceedingTheLengthLimit() {
        for (String suffix : new String[] {"\\x", "\\u000G", "\\u0", "\\", "\t", "é"}) {
            byte[] input = ("\"é\\t" + suffix).getBytes(StandardCharsets.UTF_8);
            var limits = new JsonReadLimits(1, 1, 1);
            var selected = new JsonCursor(input, limits) {};
            var skipped = new JsonCursor(input, limits) {};
            var failure = assertThrows(JsonReadException.class, selected::readString);
            var ignored = assertThrows(JsonReadException.class, () -> skipped.skipValue(0));
            assertEquals(JsonReadException.Code.SYNTAX, failure.getCode());
            assertEquals(ignored.getByteOffset(), failure.getByteOffset());
            assertEquals(ignored.getMessage(), failure.getMessage());
        }
    }

    @Test
    public void validatesSyntaxWhileSkippingValues() {
        var cursor = new Cursor("{\"unused\":[-1.25e+2,true,null,{},[\"café\"]]}");
        cursor.skipValue(0);
        cursor.finish();
        var malformed = new Cursor("{\"unused\":[true,]}");
        assertThrows(JsonReadException.class, () -> malformed.skipValue(0));
    }

    @Test
    public void validatesShortSkippedStringsWithinEachInputWindow() {
        for (String token : new String[] {"\"\"", "\"a\"", "\"1234567\"", "\"12345678\"",
                "\"a\\\"b\"", "\"aé\"", "\"🍎\"", "\"a\\tb\""}) {
            byte[] bytes = (token + ",12345678").getBytes(StandardCharsets.UTF_8);
            int size = bytes.length - 9;
            for (int end = size; end <= bytes.length; end++) {
                var cursor = new Cursor("");
                cursor.useItem(bytes, 0, end, false);
                cursor.skipValue(0);
                assertEquals(size, cursor.itemEnd());
            }
        }
        byte[] longString = "\"1234567\",12345678".getBytes(StandardCharsets.UTF_8);
        var limited = new JsonCursor(longString, new JsonReadLimits(1, 6, 1)) {};
        var limit = assertThrows(JsonReadException.class, () -> limited.skipValue(0));
        assertEquals(JsonReadException.Code.MAX_LENGTH, limit.getCode());
        var invalid = new Cursor("\"ab\t\",12345678");
        assertEquals(3, assertThrows(JsonReadException.class, () -> invalid.skipValue(0)).getByteOffset());
    }

    @Test
    public void skippedStringsValidateEscapesAndControlsAfterLongAsciiPrefixes() {
        for (int length : new int[] {7, 8, 9, 64, 513}) {
            String prefix = "\"" + "a".repeat(length);
            var cursor = new Cursor(prefix + "é\\n😀\\\"\"");
            cursor.skipValue(0);
            cursor.finish();
            for (String suffix : new String[] {"\\q\"", "\t\"", "é\\u12x4\"", "😀", "\\"}) {
                var selected = new Cursor(prefix + suffix);
                var skipped = new Cursor(prefix + suffix);
                var error = assertThrows(JsonReadException.class, selected::readString);
                var ignored = assertThrows(JsonReadException.class, () -> skipped.skipValue(0));
                assertEquals(error.getMessage(), ignored.getMessage());
                assertEquals(error.getByteOffset(), ignored.getByteOffset());
            }
        }
    }

    @Test
    public void skipsIndentedKeysAndMixedTextAcrossBlockBoundaries() {
        for (int length : new int[] {0, 1, 7, 8, 9, 32}) {
            String key = "a".repeat(length);
            String prefix = "{\r\n        \"" + key + "\" : \"é\\\"🍎" + "x".repeat(32 + length);
            var cursor = new Cursor(prefix + "\\\\\" , \"k\\u0065y\"\t:\n  \"ok\"}");
            cursor.skipValue(0);
            cursor.finish();
            for (String invalid : new String[] {"\\q\"}", "\t\"}", "\\u006z\"}", ""}) {
                var error = assertThrows(JsonReadException.class, () -> new Cursor(prefix + invalid).skipValue(0));
                assertEquals(JsonReadException.Code.SYNTAX, error.getCode());
                assertEquals(2, error.getLine());
            }

            String object = "{\"" + key + "\" : 1}";
            byte[] data = object.getBytes(StandardCharsets.UTF_8);
            var exact = new JsonCursor(data, new JsonReadLimits(1, length, 1)) {};
            exact.skipValue(0);
            exact.finish();
            if (length > 0) {
                var limited = new JsonCursor(data, new JsonReadLimits(1, length - 1, 1)) {};
                assertEquals(JsonReadException.Code.MAX_LENGTH,
                        assertThrows(JsonReadException.class, () -> limited.skipValue(0)).getCode());
            }
        }
    }

    @Test
    public void skipsScalarArraysWithinTheCurrentWindowAndLimits() {
        for (String array : new String[] {"[]", "[false]", "[null,true,false]", "[true, null]",
                "[false,0,{}]", "[true,[false,null]]", "[false,  true, null]",
                "[1,\"\",true]", "[\"1234567\",0,2]", "[1, -0.5, 23e2, \"a\\tb\"]"}) {
            byte[] source = (array + ",12345678").getBytes(StandardCharsets.UTF_8);
            for (int end = array.length(); end <= source.length; end++) {
                var cursor = new Cursor("");
                cursor.useItem(source, 0, end, false);
                cursor.skipValue(0);
                assertEquals(array.length(), cursor.itemEnd());
            }
        }
        byte[] source = "[false,null,true],12345678".getBytes(StandardCharsets.UTF_8);
        var exact = new JsonCursor(source, new JsonReadLimits(1, 0, 3)) {};
        exact.skipValue(0);
        exact.expect(',');
        for (int limit = 0; limit < 3; limit++) {
            var cursor = new JsonCursor(source, new JsonReadLimits(1, 0, limit)) {};
            var error = assertThrows(JsonReadException.class, () -> cursor.skipValue(0));
            assertEquals(JsonReadException.Code.MAX_ITEMS, error.getCode());
            assertEquals("/" + limit, error.getPointer());
        }
        var nested = new JsonCursor(source, new JsonReadLimits(1, 0, 3)) {};
        assertEquals(JsonReadException.Code.DEPTH,
                assertThrows(JsonReadException.class, () -> nested.skipValue(1)).getCode());
    }

    @Test
    public void keepsArrayCountsWhenLiteralsGiveWayToOtherValues() {
        for (String value : new String[] {"1.25", "\"東京\"", "{\"a\":true}", "[null,0]", "true "}) {
            String prefix = "[true,false,null,\r\n ";
            byte[] source = (prefix + value + ",false],12345678").getBytes(StandardCharsets.UTF_8);
            var exact = new JsonCursor(source, new JsonReadLimits(2, 4, 5)) {};
            exact.skipValue(0);
            exact.expect(',');
            for (int limit : new int[] {3, 4}) {
                var cursor = new JsonCursor(source, new JsonReadLimits(2, 4, limit)) {};
                var error = assertThrows(JsonReadException.class, () -> cursor.skipValue(0));
                assertEquals(JsonReadException.Code.MAX_ITEMS, error.getCode());
                assertEquals("/" + limit, error.getPointer());
                String before = limit == 3 ? prefix : prefix + value + ",";
                assertEquals(before.getBytes(StandardCharsets.UTF_8).length, error.getByteOffset());
            }
        }
    }

    @Test
    public void skippedScalarArraysPreserveLimitsAndSeparatorErrors() {
        String prefix = "[0, \"seven77\", 2, ";
        byte[] source = (prefix + "[1],true],12345678").getBytes(StandardCharsets.UTF_8);
        var exact = new JsonCursor(source, new JsonReadLimits(2, 7, 5)) {};
        exact.skipValue(0);
        exact.expect(',');
        for (int limit = 0; limit < 5; limit++) {
            var cursor = new JsonCursor(source, new JsonReadLimits(2, 7, limit)) {};
            var error = assertThrows(JsonReadException.class, () -> cursor.skipValue(0));
            assertEquals(JsonReadException.Code.MAX_ITEMS, error.getCode());
            assertEquals("/" + limit, error.getPointer());
        }
        var limited = new JsonCursor(source, new JsonReadLimits(2, 6, 5)) {};
        var length = assertThrows(JsonReadException.class, () -> limited.skipValue(0));
        assertEquals(JsonReadException.Code.MAX_LENGTH, length.getCode());
        assertEquals("/1", length.getPointer());

        for (String token : new String[] {"", "01", "3e+", "\"x\"y", "\"\\q\""}) {
            var cursor = new Cursor(prefix + token + "],12345678");
            var error = assertThrows(JsonReadException.class, () -> cursor.skipValue(0));
            assertEquals(JsonReadException.Code.SYNTAX, error.getCode());
            assertEquals("/3", error.getPointer());
        }
    }

    @Test
    public void rejectsTrailingCommasAfterSkippedLiteralPrefixes() {
        for (String gap : new String[] {"", " ", "\r\n\t"}) {
            String prefix = "[null,true," + gap;
            byte[] source = (prefix + "],12345678").getBytes(StandardCharsets.UTF_8);
            for (int limit : new int[] {2, 3, Integer.MAX_VALUE}) {
                var cursor = new JsonCursor(source, new JsonReadLimits(1, 0, limit)) {};
                var error = assertThrows(JsonReadException.class, () -> cursor.skipValue(0));
                assertEquals(JsonReadException.Code.SYNTAX, error.getCode());
                assertEquals(prefix.length(), error.getByteOffset());
            }
        }
    }

    @Test
    public void reportsTheFirstWrongByteInsideSkippedLiteralArrays() {
        for (String value : new String[] {"truX", "falsX", "nulX", "trueX", "nullX"}) {
            String input = "[true," + value + "],12345678";
            var cursor = new Cursor(input);
            var error = assertThrows(JsonReadException.class, () -> cursor.skipValue(0));
            assertEquals(JsonReadException.Code.SYNTAX, error.getCode());
            assertEquals(input.indexOf('X'), error.getByteOffset());
            assertEquals("/1", error.getPointer());
        }
    }

    @Test
    public void locatesEveryMissingOrIncorrectLiteralByte() {
        for (String word : new String[] {"true", "false", "null"}) {
            for (int i = 1; i < word.length(); i++) {
                for (String suffix : new String[] {"", "x", "x12345678"}) {
                    String token = word.substring(0, i) + suffix;
                    var selected = new Cursor(token);
                    var skipped = new Cursor(token);
                    var error = assertThrows(JsonReadException.class, () -> {
                        if (word.equals("null")) {
                            selected.takeNull();
                        } else {
                            selected.readBoolean();
                        }
                    });
                    var ignored = assertThrows(JsonReadException.class, () -> skipped.skipValue(0));
                    assertEquals(JsonReadException.Code.SYNTAX, error.getCode());
                    assertEquals(i, error.getByteOffset());
                    assertEquals(error.getMessage(), ignored.getMessage());
                }
            }
        }
    }

    @Test
    public void resetsSkippedArrayCountsAndDecodesEachActiveKey() {
        String prefix = "{\"🐝\\u002F\":[[true,null],{\"\\u6771京~\":[false,{},";
        byte[] source = (prefix + "0]}]}").getBytes(StandardCharsets.UTF_8);
        var cursor = new JsonCursor(source, new JsonReadLimits(5, 10, 2)) {};
        var error = assertThrows(JsonReadException.class, () -> cursor.skipValue(0));
        assertEquals(JsonReadException.Code.MAX_ITEMS, error.getCode());
        assertEquals(prefix.getBytes(StandardCharsets.UTF_8).length, error.getByteOffset());
        assertEquals("/🐝~1/1/東京~0/2", error.getPointer());
    }

    @Test
    public void locatesSyntaxErrorsInSkippedValues() {
        String input = "{\n\"a\":[1,{\"k\\u002fy\":\"x\\q\"}]}";
        var cursor = new Cursor(input);
        var failure = assertThrows(JsonReadException.class, () -> cursor.skipValue(0));
        assertEquals(JsonReadException.Code.SYNTAX, failure.getCode());
        assertEquals("/a/1/k~1y", failure.getPointer());
        assertEquals(input.indexOf('q'), failure.getByteOffset());
        assertEquals(2, failure.getLine());
        assertEquals(input.indexOf('q') - 1, failure.getColumn());
        var incomplete = new Cursor("[1,");
        var end = assertThrows(JsonReadException.class, () -> incomplete.skipValue(0));
        assertEquals(3, end.getByteOffset());
        assertEquals("/1", end.getPointer());
    }

    @Test
    public void reportsByteOffsetsInUtf8() {
        var cursor = new Cursor("\"é\"!");
        assertEquals("é", cursor.readString());
        var failure = assertThrows(JsonReadException.class, cursor::finish);
        assertEquals(4, failure.getByteOffset());
    }

    @Test
    public void rejectsMalformedUtf8InSelectedAndSkippedStrings() {
        for (String encoded : new String[] {
                "80", "c080", "c2", "e09f80", "eda080", "e282", "f08fbfbf", "f4908080", "f5808080"}) {
            byte[] bytes = java.util.HexFormat.of().parseHex("22" + encoded + "22");
            var selected = new JsonCursor(bytes) {};
            var skipped = new JsonCursor(bytes) {};
            var error = assertThrows(encoded, JsonReadException.class, selected::readString);
            var ignored = assertThrows(encoded, JsonReadException.class, () -> skipped.skipValue(0));
            assertEquals(JsonReadException.Code.SYNTAX, error.getCode());
            assertEquals(error.getCode(), ignored.getCode());
            assertEquals(error.getByteOffset(), ignored.getByteOffset());
        }
    }

    @Test
    public void validatesUtf8RangesAfterSkippedEscapesAndMultibyteText() {
        String prefix = "\"\\t東京🍎";
        for (String text : new String[] {"\u0080\u07ff", "\u0800\ud7ff", "\ue000\uffff", "\ud800\udc00\udbff\udfff"}) {
            String token = prefix + text + "\"";
            var selected = new Cursor(token);
            assertEquals("\t東京🍎" + text, selected.readString());
            var skipped = new Cursor(token);
            skipped.skipValue(0);
            skipped.finish();
        }
        byte[] head = prefix.getBytes(StandardCharsets.UTF_8);
        for (String encoded : new String[] {"e09f80", "eda080", "f08fbfbf", "f4908080"}) {
            byte[] tail = java.util.HexFormat.of().parseHex(encoded + "22");
            byte[] token = java.util.Arrays.copyOf(head, head.length + tail.length);
            System.arraycopy(tail, 0, token, head.length, tail.length);
            var selected = new JsonCursor(token) {};
            var skipped = new JsonCursor(token) {};
            var error = assertThrows(JsonReadException.class, selected::readString);
            var ignored = assertThrows(JsonReadException.class, () -> skipped.skipValue(0));
            assertEquals(head.length + 1, error.getByteOffset());
            assertEquals(error.getMessage(), ignored.getMessage());
            assertEquals(error.getByteOffset(), ignored.getByteOffset());
        }
    }

    @Test
    public void verifiesEachUtf8ContinuationWithinTheCurrentWindow() {
        for (String text : new String[] {"\u0080", "\u07ff", "\u0800", "\ud7ff", "\ue000", "😀", "\udbff\udfff"}) {
            byte[] source = ("\"12345678" + text + "\"").getBytes(StandardCharsets.UTF_8);
            for (int at = 10; at < source.length - 1; at++) {
                for (boolean truncated : new boolean[] {true, false}) {
                    byte[] bytes = source.clone();
                    if (!truncated) {
                        bytes[at] = 'x';
                    }
                    var selected = new Cursor("");
                    var skipped = new Cursor("");
                    int end = truncated ? at : bytes.length;
                    selected.useItem(bytes, 0, end, false);
                    skipped.useItem(bytes, 0, end, false);
                    var error = assertThrows(JsonReadException.class, selected::readString);
                    var ignored = assertThrows(JsonReadException.class, () -> skipped.skipValue(0));
                    assertEquals(JsonReadException.Code.SYNTAX, error.getCode());
                    assertEquals(at, error.getByteOffset());
                    assertEquals(error.getMessage(), ignored.getMessage());
                    assertEquals(at, ignored.getByteOffset());
                }
            }
        }
    }

    @Test
    public void readsProjectedScalarsWithoutRounding() {
        var cursor = new Cursor("[ true, false, 1.00e2, 0.1234567890123456789 ]");
        cursor.expect('[');
        assertEquals(true, cursor.readBoolean());
        cursor.expect(',');
        assertEquals(false, cursor.readBoolean());
        cursor.expect(',');
        assertEquals(100L, cursor.readInteger());
        cursor.expect(',');
        assertEquals(new BigDecimal("0.1234567890123456789"), cursor.readDecimal());
        cursor.expect(']');
        cursor.finish();
        assertThrows(JsonReadException.class, () -> new Cursor("1.01").readInteger());
        assertThrows(JsonReadException.class, () -> new Cursor("9223372036854775808").readInteger());
        assertThrows(JsonReadException.class, () -> new Cursor("0").readBoolean());
    }

    @Test
    public void preservesExactScaleAcrossPlainAndExponentForms() {
        for (String token : new String[] {"0", "-0", "0.000", "-0.00", "1.20", "-0.00000000000000001",
                "999999999999999999", "-999999999999999999", "99999999999999999.9", "9999999999999999999",
                "-999999999999999999.9", "9223372036854775807", "-9223372036854775808",
                "1e2", "-1.20E+2", "0.10e-9", "1234567890123456789.0123400e-12"}) {
            var cursor = new Cursor(" \n" + token + " ");
            assertEquals(token, new BigDecimal(token), cursor.readDecimal());
            cursor.finish();
        }
    }

    @Test
    public void selectedAndSkippedNumbersStopAtTheSameByte() {
        for (String token : new String[] {"-", "1.", "-0.", "1e", "0e+", "1.25E-", "-9.0e+"}) {
            for (String suffix : new String[] {"", ",", "x", " "}) {
                var selected = new Cursor(token + suffix);
                var skipped = new Cursor(token + suffix);
                var error = assertThrows(JsonReadException.class, selected::readDecimal);
                var ignored = assertThrows(JsonReadException.class, () -> skipped.skipValue(0));
                assertEquals(JsonReadException.Code.SYNTAX, error.getCode());
                assertEquals(token.length(), error.getByteOffset());
                assertEquals(error.getMessage(), ignored.getMessage());
            }
        }
        for (String token : new String[] {"01", "-01.2", "0.5.0", "1e2e3", "12+3"}) {
            var selected = new Cursor(token);
            var skipped = new Cursor(token);
            selected.readDecimal();
            skipped.skipValue(0);
            var error = assertThrows(JsonReadException.class, selected::finish);
            var ignored = assertThrows(JsonReadException.class, skipped::finish);
            assertEquals(error.getMessage(), ignored.getMessage());
        }
    }

    @Test
    public void preservesScaleAndCarriesAcrossDecimalWordBoundaries() {
        for (String digits : new String[] {"9".repeat(18), "9223372036854775807", "9223372036854775808",
                "18446744073709551615", "18446744073709551616", "18446744073709551617",
                "79228162514264337593543950336", "9".repeat(38), "1" + "0".repeat(38)}) {
            for (int dot = 1; dot <= digits.length(); dot++) {
                String coefficient = dot == digits.length() ? digits : digits.substring(0, dot) + "." + digits.substring(dot);
                for (String exponent : new String[] {"", "e+09", "E-999999999", "e0000000001"}) {
                    for (String sign : new String[] {"", "-"}) {
                        String token = sign + coefficient + exponent;
                        var cursor = new Cursor(token);
                        assertEquals(token, new BigDecimal(token), cursor.readDecimal());
                        cursor.finish();
                    }
                }
            }
        }
    }

    @Test
    public void wideDecimalsStayIndependentAcrossMagnitudeReuse() {
        String[] tokens = {"-99999999999999999999999999999999999.900", "18446744073709551616e-3",
                "1234567890123456789.0123400e-12", "0.0000000000000000000000000000000000100", "-0.00E+9"};
        var cursor = new Cursor(String.join(",", tokens));
        BigDecimal[] values = new BigDecimal[tokens.length];
        for (int i = 0; i < tokens.length; i++) {
            if (i > 0) {
                cursor.expect(',');
            }
            values[i] = cursor.readDecimal();
        }
        cursor.finish();
        for (int i = 0; i < tokens.length; i++) {
            assertEquals(tokens[i], new BigDecimal(tokens[i]), values[i]);
        }
    }

    @Test
    public void preservesDecimalScaleAcrossBufferGrowthAndReuse() {
        String[] tokens = {"1e-2", "9".repeat(64), "-" + "8".repeat(70) + ".000e+12",
                "-0.00E+3", "7e2147483647", "1e-2147483647", "0.00100"};
        var cursor = new Cursor(String.join(",", tokens));
        for (int i = 0; i < tokens.length; i++) {
            if (i != 0) {
                cursor.expect(',');
            }
            assertEquals(tokens[i], new BigDecimal(tokens[i]), cursor.readDecimal());
        }
        cursor.finish();
    }

    @Test
    public void decimalParsingPreservesTheLastDecodedName() {
        var cursor = new Cursor("{\"価格🍎\":-1.2300e+12}");
        cursor.expect('{');
        boolean escaped = cursor.scanString();
        cursor.expect(':');
        assertEquals(new BigDecimal("-1.2300e+12"), cursor.readDecimal());
        assertEquals("価格🍎", cursor.decodeString(escaped));
        cursor.expect('}');
        cursor.finish();
    }

    @Test
    public void reportsDecimalRangeAtTheTokenStart() {
        for (String token : new String[] {"1e2147483649", "1.0e-2147483647", "-1e-2147483649"}) {
            var cursor = new Cursor("  " + token);
            var failure = assertThrows(JsonReadException.class, cursor::readDecimal);
            assertEquals(JsonReadException.Code.DECIMAL_RANGE, failure.getCode());
            assertEquals(2, failure.getByteOffset());
        }
    }

    @Test
    public void matchesBigDecimalAcrossAllShortDecimalPointPositions() {
        String digits = "9234567890123456789";
        for (int length = 1; length <= digits.length(); length++) {
            for (int scale = 0; scale < length; scale++) {
                var expected = new BigDecimal(digits.substring(0, length)).movePointLeft(scale);
                for (var value : new BigDecimal[] {expected, expected.negate()}) {
                    var cursor = new Cursor(value.toPlainString());
                    assertEquals(value, cursor.readDecimal());
                    cursor.finish();
                }
            }
        }
    }

    @Test
    public void readsPlainIntegersAndPreservesExactFallbackRules() {
        for (String token : new String[] {"0", "-0", "7", "-123456789012345678", "999999999999999999",
                "1234567890123456789", "-9223372036854775808", "9223372036854775807",
                "1.00", "1.01e2", "1000E-2", "-0.0000"}) {
            var input = new Cursor(" \n" + token + ",42");
            assertEquals(token, new BigDecimal(token).longValueExact(), input.readInteger());
            input.expect(',');
            assertEquals(42L, input.readInteger());
            input.finish();
        }
        for (String token : new String[] {"01", "-01", "-", "+1", "1e", "1.1", "10e-2",
                "false", "9223372036854775808", "-9223372036854775809"}) {
            var expected = assertThrows(JsonReadException.class, () -> {
                var input = new Cursor(token);
                input.readInteger(null, false, null, false);
                input.finish();
            });
            var actual = assertThrows(JsonReadException.class, () -> {
                var input = new Cursor(token);
                input.readInteger();
                input.finish();
            });
            assertEquals(token, expected.getCode(), actual.getCode());
            assertEquals(token, expected.getByteOffset(), actual.getByteOffset());
        }
    }

    @Test
    public void preservesIntegerRangeAndBoundDiagnostics() {
        assertEquals(Long.MAX_VALUE, new Cursor("9223372036854775807").readInteger());
        assertEquals(Long.MIN_VALUE, new Cursor("-9223372036854775808").readInteger());
        assertEquals(-12L, new Cursor("-12.00").readInteger());
        var fractional = assertThrows(JsonReadException.class, () -> new Cursor("  -0.01").readInteger());
        assertEquals(JsonReadException.Code.INTEGER_RANGE, fractional.getCode());
        assertEquals(2, fractional.getByteOffset());
        var bound = assertThrows(JsonReadException.class,
                () -> new Cursor("  1.00").readDecimal(null, false, BigDecimal.ONE, true));
        assertEquals(JsonReadException.Code.EXCLUSIVE_MAXIMUM, bound.getCode());
        assertEquals(2, bound.getByteOffset());
    }

    @Test
    public void directNamesRespectTheItemWindowAndPreserveMemberState() {
        var cursor = new Cursor("");
        byte[] source = "xx\"price\":42".getBytes(StandardCharsets.UTF_8);
        for (int length = 0; length < Long.BYTES; length++) {
            cursor.useItem(source, 2, 2 + length, true);
            assertEquals(0L, cursor.nameWord());
            assertEquals(2, cursor.itemEnd());
        }
        cursor.useItem(source, 2, source.length, false);
        assertEquals(0x3a22656369727022L, cursor.nameWord());
        assertEquals(7, cursor.acceptName(5, 7));
        assertEquals("price", cursor.decodeString(false));
        assertEquals(42, cursor.readInteger());
        cursor.finish();
    }

    @Test
    public void unmatchedNamesRespectColonsLimitsAndWindowEnds() {
        for (String gap : new String[] {"", " ", "\r\n\t"}) {
            var cursor = new Cursor("\"unknown\"" + gap + ":42");
            assertEquals(true, cursor.skipUnmatchedName(cursor.nameWord()));
            assertEquals(42, cursor.readInteger());
            cursor.finish();
        }
        byte[] source = "\"unknown\":42".getBytes(StandardCharsets.UTF_8);
        var cursor = new Cursor("");
        cursor.useItem(source, 0, 9, false);
        var missing = assertThrows(JsonReadException.class, () -> cursor.skipUnmatchedName(cursor.nameWord()));
        assertEquals(9, missing.getByteOffset());
        var limited = new JsonCursor(source, new JsonReadLimits(1, 6, 1)) {};
        assertEquals(false, limited.skipUnmatchedName(limited.nameWord()));
        assertEquals(0, limited.itemEnd());
        assertEquals(JsonReadException.Code.MAX_LENGTH,
                assertThrows(JsonReadException.class, limited::scanString).getCode());
        for (String name : new String[] {"café", "a\\tb"}) {
            var mixed = new Cursor("\"" + name + "\":12345678");
            assertEquals(false, mixed.skipUnmatchedName(mixed.nameWord()));
            assertEquals(0, mixed.itemEnd());
            assertEquals(name.replace("\\t", "\t"), mixed.readString());
        }
    }

    @Test
    public void detectsDuplicatesInBothMaskWidths() {
        var cursor = new Cursor("");
        assertEquals(4, cursor.mark(0, 2));
        int high = cursor.mark(0, 31);
        assertEquals(Integer.MIN_VALUE, high);
        assertThrows(JsonReadException.class, () -> cursor.mark(high, 31));
        assertEquals(Integer.MIN_VALUE + 1, cursor.mark(high, 0));
        long seen = cursor.mark(0L, 63);
        assertEquals(Long.MIN_VALUE, seen);
        assertThrows(JsonReadException.class, () -> cursor.mark(seen, 63));
        assertEquals(Long.MIN_VALUE + 1, cursor.mark(seen, 0));
    }

    @Test
    public void preservesLargeStreamLocationsAcrossSerialization() throws Exception {
        long offset = 2L * Integer.MAX_VALUE + 9;
        var failure = new JsonReadException("Unexpected token", JsonReadException.Code.SYNTAX,
                offset, 1L + Integer.MAX_VALUE, Integer.MAX_VALUE, "/12", null, null);
        var bytes = new ByteArrayOutputStream();
        try (var out = new ObjectOutputStream(bytes)) {
            out.writeObject(failure);
        }
        try (var in = new ObjectInputStream(new ByteArrayInputStream(bytes.toByteArray()))) {
            var restored = (JsonReadException) in.readObject();
            assertEquals(offset, restored.getByteOffsetLong());
            assertEquals(1L + Integer.MAX_VALUE, restored.getLineLong());
            assertEquals(Integer.MAX_VALUE, restored.getColumn());
            assertEquals("/12", restored.getPointer());
            assertThrows(ArithmeticException.class, restored::getByteOffset);
            assertThrows(ArithmeticException.class, restored::getLine);
        }
    }

    @Test
    public void preservesFailureDetailsAcrossSerialization() throws Exception {
        var cursor = new Cursor("\"é\"!");
        cursor.readString();
        var failure = assertThrows(JsonReadException.class, cursor::finish);
        var bytes = new ByteArrayOutputStream();
        try (var output = new ObjectOutputStream(bytes)) {
            output.writeObject(failure);
        }
        try (var input = new ObjectInputStream(new ByteArrayInputStream(bytes.toByteArray()))) {
            var restored = (JsonReadException) input.readObject();
            assertEquals(failure.getMessage(), restored.getMessage());
            assertEquals(failure.getByteOffset(), restored.getByteOffset());
            assertEquals(failure.getCode(), restored.getCode());
            assertEquals(failure.getPointer(), restored.getPointer());
            assertEquals(failure.getLine(), restored.getLine());
            assertEquals(failure.getColumn(), restored.getColumn());
        }
        assertEquals(5715992594638811658L, ObjectStreamClass.lookup(JsonReadException.class).getSerialVersionUID());
    }
}
