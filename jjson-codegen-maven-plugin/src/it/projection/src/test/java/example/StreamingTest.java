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

import de.grobmeier.jjson.stream.JsonArraySession;
import de.grobmeier.jjson.stream.JsonReadException;
import de.grobmeier.jjson.stream.JsonReadException.Code;
import de.grobmeier.jjson.stream.JsonReadLimits;
import example.generated.ContactsReader;
import example.generated.PricesReader;
import example.generated.ScoresReader;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.Test;

import static example.ReaderAssertions.bytes;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

public class StreamingTest {
    private static InputStream chunks(String text) {
        return chunks(text, 1);
    }

    private static InputStream chunks(String text, int size) {
        return new ByteArrayInputStream(bytes(text)) {
            @Override
            public int read(byte[] b, int off, int len) {
                return super.read(b, off, Math.min(size, len));
            }

            @Override
            public void close() {
                fail("Reader closed the supplied stream");
            }
        };
    }

    @Test
    public void deliversEachRecordOnceWhenTheInputWindowEndsInsideAnItem() throws IOException {
        String text = """
                [{"address":{"city":"Fünf 🍎, ] \\u0041"}},\r
                 {"address":null,"previous":{"city":"Oslo"}},null]
                """;
        var expected = ContactsReader.read(bytes(text));
        for (int size = 1; size <= bytes(text).length; size++) {
            var actual = new ArrayList<ContactsReader.Contact>();
            ContactsReader.forEach(chunks(text, size), actual::add);
            assertEquals("chunk size " + size, expected, actual);
        }
    }

    @Test
    public void waitsForTheFullNumberAndItsDelimiter() throws IOException {
        String text = "[5.0000000000e0,1.0000000000e1,0]";
        for (int size = 1; size <= text.length(); size++) {
            var scores = new ArrayList<Long>();
            ScoresReader.forEach(chunks(text, size), scores::add);
            assertEquals(List.of(5L, 10L, 0L), scores);
        }
        var failure = assertThrows(JsonReadException.class, () ->
                ScoresReader.forEach(chunks(text, 64), JsonReadLimits.DEFAULT, 8, ignored -> fail()));
        assertEquals(Code.MAX_ITEM_BYTES, failure.getCode());
        assertEquals(9, failure.getByteOffset());

        var invalid = assertThrows(JsonReadException.class, () ->
                ScoresReader.forEach(chunks("[5.0000000e1]", 10), ignored -> fail()));
        assertEquals(Code.ENUM, invalid.getCode());
        assertEquals("/0", invalid.getPointer());
    }

    @Test
    public void keepsAbsoluteLocationsAfterDirectAndSplitReads() {
        String first = "{\"address\":{\"city\":\"12345678東京 🍎\"}}";
        for (String invalid : List.of("{\"address\":{\"city\":false}}", "{\"address\":null,\"address\":null}",
                "{\"previous\":null}", "{\"address\":{\"city\":\"\\x\"}}")) {
            String text = "[" + first + ",\r\n" + first + ", " + invalid + "]";
            var expected = assertThrows(JsonReadException.class, () -> ContactsReader.read(bytes(text)));
            for (int size : new int[] {8, 29, 48, 64, 97, 8192}) {
                var delivered = new ArrayList<ContactsReader.Contact>();
                var actual = assertThrows(JsonReadException.class, () ->
                        ContactsReader.forEach(chunks(text, size), delivered::add));
                assertEquals(2, delivered.size());
                compare(expected, actual);
            }
        }
    }

    @Test
    public void countsUtf8ColumnsAcrossEveryWordBoundary() {
        for (int padding = 0; padding < Long.BYTES; padding++) {
            String city = "x".repeat(padding) + "é東京🍎".repeat(4) + "\\ud83c\\udf4e";
            for (String lineBreak : List.of("", "\n", "\r", "\r\n")) {
                String prefix = "[{\"address\":" + lineBreak + "{\"city\":\"" + city + "\"}},";
                String input = prefix + "false]";
                var error = assertThrows(JsonReadException.class, () ->
                        ContactsReader.forEach(new ByteArrayInputStream(bytes(input)), ignored -> {}));
                assertEquals("/1", error.getPointer());
                assertEquals(bytes(prefix).length, error.getByteOffset());
                assertEquals(lineBreak.isEmpty() ? 1 : 2, error.getLine());
                int start = Math.max(prefix.lastIndexOf('\n'), prefix.lastIndexOf('\r')) + 1;
                assertEquals(1 + prefix.codePointCount(start, prefix.length()), error.getColumn());
            }
        }
    }

    @Test
    public void countsOneColumnAtEachUtf8WidthBoundary() {
        var session = ContactsReader.newSession();
        for (int scalar : new int[] {0x7f, 0x80, 0x7ff, 0x800, 0xffff, 0x10000, 0x10ffff}) {
            String value = Character.toString(scalar).repeat(8);
            String prefix = "[{\"address\":{\"city\":\"" + value + "\"},\"skip\":\"" + value + "\"},";
            var error = assertThrows(JsonReadException.class, () ->
                    session.forEach(chunks(prefix + "false]", 256), ignored -> {}));
            assertEquals(Code.TYPE, error.getCode());
            assertEquals("/1", error.getPointer());
            assertEquals(bytes(prefix).length, error.getByteOffsetLong());
            assertEquals(1 + prefix.codePointCount(0, prefix.length()), error.getColumnLong());
        }
    }

    @Test
    public void countsColumnsAfterMixedSkippedValuesAndLineBreaks() {
        for (int padding = 0; padding < Long.BYTES; padding++) {
            String prefix = "[{\"address\":null,\"skip\":[true,null,\r\n\t\""
                    + "x".repeat(padding) + "é🍎東京".repeat(4) + "\",[false,0]]},";
            String text = prefix + "false]";
            var expected = assertThrows(JsonReadException.class, () -> ContactsReader.read(bytes(text)));
            for (int chunk : new int[] {1, 23, 256}) {
                var actual = assertThrows(JsonReadException.class, () ->
                        ContactsReader.forEach(chunks(text, chunk), ignored -> {}));
                compare(expected, actual);
                assertEquals(2, actual.getLine());
                assertEquals(1 + prefix.codePointCount(prefix.indexOf('\n') + 1, prefix.length()), actual.getColumn());
            }
        }
    }

    @Test
    public void deliversImmutableValuesAcrossOneByteReads() throws IOException {
        var contacts = new ArrayList<ContactsReader.Contact>();
        String json = """
                [null, {"address":{"city":"Tokyo 東京 🍎 \\u0041,]\\\""}},\r
                 {"address":null,"alternates":[{"city":"Bonn"}]}]
                """;
        ContactsReader.forEach(chunks(json), contacts::add);
        assertEquals(ContactsReader.read(bytes(json)), contacts);
        ContactsReader.forEach(chunks(" null "), contacts::add);
        ContactsReader.forEach(chunks("[]"), contacts::add);
        assertEquals(3, contacts.size());

        var prices = new ArrayList<Map<String, BigDecimal>>();
        String values = "[{\"a\":2.30e+1},{\"b\":1.20}]";
        PricesReader.forEach(chunks(values), prices::add);
        assertEquals(PricesReader.read(bytes(values)), prices);
        assertThrows(UnsupportedOperationException.class, () -> prices.get(0).clear());

        var scores = new ArrayList<Long>();
        ScoresReader.forEach(chunks("[0,5.0,1e1]"), scores::add);
        assertEquals(List.of(0L, 5L, 10L), scores);
    }

    @Test
    public void startsSmallAndGrowsOnlyBetweenReads() throws IOException {
        for (int padding : new int[] {0, 250, 255, 256, 257, 9000}) {
            String text = "[" + " ".repeat(padding) + "0,5,10]";
            var requests = new ArrayList<Integer>();
            var source = new ByteArrayInputStream(bytes(text)) {
                @Override
                public int available() {
                    throw new AssertionError("The reader must not rely on available()");
                }

                @Override
                public int read(byte[] b, int off, int len) {
                    requests.add(len);
                    return super.read(b, off, len);
                }
            };
            var scores = new ArrayList<Long>();
            ScoresReader.forEach(source, scores::add);
            assertEquals(List.of(0L, 5L, 10L), scores);
            assertEquals(256, (int) requests.get(0));
            assertEquals(padding == 0 ? 256 : 8192, (int) requests.get(requests.size() - 1));
        }
    }

    @Test
    public void deliversBufferedContainersBeforeTheNextRead() {
        String first = "{\"address\":null,\"skip\":\"" + "x".repeat(128) + "\"}";
        String last = "{\"skip\":[{\"text\":\"}]\\\"{\"}],\"address\":null}";
        String items = first + "," + last + ",";
        byte[] data = bytes("[" + " ".repeat(256 + 8192 - 1 - items.length()) + items);
        var failure = new IOException("end of supplied bytes");
        var input = new InputStream() {
            private final ByteArrayInputStream source = new ByteArrayInputStream(data);

            @Override
            public int read(byte[] b, int off, int len) throws IOException {
                int count = source.read(b, off, len);
                if (count < 0) {
                    throw failure;
                }
                return count;
            }

            @Override
            public int read() {
                throw new AssertionError("Unexpected single-byte read");
            }
        };
        var contacts = new ArrayList<ContactsReader.Contact>();
        assertSame(failure, assertThrows(IOException.class, () -> ContactsReader.forEach(input, contacts::add)));
        assertEquals(ContactsReader.read(bytes("[" + first + "," + last + "]")), contacts);
    }

    @Test
    public void alternatingWidthsKeepEarlierCallbacksAndAbsoluteLocations() throws IOException {
        String wide = "{\"address\":null,\"skip\":\"" + "x".repeat(512) + "\"}";
        String item = "{\"address\":{\"city\":\"Å🍎\"},\"skip\":[{\"k\":\"}\\\"\"}]}";
        String start = wide + ",null,";
        var session = ContactsReader.newSession();
        for (int split = 5; split < bytes(item).length; split++) {
            String prefix = "[" + " ".repeat(256 + 8192 - 1 - start.length() - split) + start;
            String text = prefix + item + "]";
            var actual = new ArrayList<ContactsReader.Contact>();
            session.forEach(chunks(text, 8192), actual::add);
            assertEquals(ContactsReader.read(bytes(text)), actual);

            String invalid = prefix + item.replace("Å", "\\q") + "]";
            var expected = assertThrows(JsonReadException.class, () -> ContactsReader.read(bytes(invalid)));
            actual.clear();
            var error = assertThrows(JsonReadException.class, () -> session.forEach(chunks(invalid, 8192), actual::add));
            compare(expected, error);
            assertEquals(2, actual.size());
            assertNull(actual.get(1));
        }
    }

    @Test
    public void splitContainersKeepEscapesAndErrorLocationsAcrossRefills() throws IOException {
        String first = "{\"address\":null,\"skip\":\"" + "x".repeat(128) + "\"}";
        String item = "{\"skip\":[{\"text\":\"🍎}\\\\\\\"[\"}],\"address\":{\"city\":\"Bonn\"}}";
        for (int end : new int[] {256, 256 + 8192}) {
            for (int split = 1; split <= bytes(item).length; split++) {
                String prefix = "[" + " ".repeat(end - first.length() - 2 - split) + first + ",";
                String text = prefix + item + "]";
                var contacts = new ArrayList<ContactsReader.Contact>();
                ContactsReader.forEach(chunks(text, 8192), contacts::add);
                assertEquals(ContactsReader.read(bytes(text)), contacts);

                String invalid = prefix + item.replace("Bonn", "\\q") + "]";
                var expected = assertThrows(JsonReadException.class, () -> ContactsReader.read(bytes(invalid)));
                var delivered = new ArrayList<ContactsReader.Contact>();
                var error = assertThrows(JsonReadException.class, () ->
                        ContactsReader.forEach(chunks(invalid, 8192), delivered::add));
                compare(expected, error);
                assertEquals(1, delivered.size());
            }
        }
    }

    @Test
    public void splitsInsidePlainBlocksAndEscapedQuotesKeepTheNextItem() throws IOException {
        String first = "{\"address\":null,\"skip\":\"" + "x".repeat(256) + "\"}";
        var session = ContactsReader.newSession();
        for (int extra = 0; extra < Long.BYTES; extra++) {
            String start = "{\"skip\":\"" + "a".repeat(32 + extra);
            String item = start + "\\\"}][{\\\\🍎\",\"address\":{\"city\":\"Bonn\"}}";
            for (int split = 0; split <= 12; split++) {
                int padding = 256 + 8192 - 2 - first.length() - start.length() - split;
                String text = "[" + " ".repeat(padding) + first + "," + item + ",null]";
                var values = new ArrayList<ContactsReader.Contact>();
                session.forEach(chunks(text, 8192), values::add);
                assertEquals(ContactsReader.read(bytes(text)), values);
            }
        }
    }

    @Test
    public void countsWhitespaceAndUtf8OnceWhenACompletedItemPrecedesAnError() {
        var session = ContactsReader.newSession();
        for (String line : new String[] {"", "\n", "\r", "\r\n", "\n\r", "\r\n\r\n"}) {
            for (int spaces : new int[] {0, 7, 8, 9, 23}) {
                String indent = line + " ".repeat(spaces) + "\t";
                String item = "{\"é\": [\"🍎\"," + indent + "\"a\\nb\"]," + indent
                        + "\"address\":{\"city\":\"Å東京🍎\"},\"漢\":\"é\\u00e9🍎\"}";
                String text = "[\r\n " + item + "," + item + ",false]";
                var expected = assertThrows(JsonReadException.class, () -> ContactsReader.read(bytes(text)));
                for (int chunk : new int[] {1, 23, 256, 8192}) {
                    var values = new ArrayList<ContactsReader.Contact>();
                    var actual = assertThrows(JsonReadException.class, () ->
                            session.forEach(chunks(text, chunk), values::add));
                    compare(expected, actual);
                    assertEquals(2, values.size());
                }
            }
        }
    }

    @Test
    public void retriesSplitObjectsOnceAndKeepsTheOriginalLocation() throws IOException {
        String item = "{\"skip\":[false,null,true],\"address\":{\"city\":\"Å🍎\\nKyoto\"}}";
        int size = bytes(item).length;
        for (int split = 2; split < size; split++) {
            String prefix = "[null,\r\n" + " ".repeat(256 + 8192 - 8 - split);
            String text = prefix + item + ",null]";
            var actual = new ArrayList<ContactsReader.Contact>();
            ContactsReader.forEach(chunks(text, 8192), JsonReadLimits.DEFAULT, size, actual::add);
            assertEquals(ContactsReader.read(bytes(text)), actual);

            String invalid = prefix + item.replace("Kyoto", "\\q") + "]";
            var expected = assertThrows(JsonReadException.class, () -> ContactsReader.read(bytes(invalid)));
            var delivered = new ArrayList<ContactsReader.Contact>();
            var error = assertThrows(JsonReadException.class, () ->
                    ContactsReader.forEach(chunks(invalid, 8192), delivered::add));
            compare(expected, error);
            assertEquals(1, delivered.size());

            var large = assertThrows(JsonReadException.class, () ->
                    ContactsReader.forEach(chunks(text, 8192), JsonReadLimits.DEFAULT, size - 1, ignored -> {}));
            assertEquals(Code.MAX_ITEM_BYTES, large.getCode());
            assertEquals(bytes(prefix).length + size - 1, large.getByteOffset());
        }
    }

    @Test
    public void keepsUtf8AndEscapesAtBlockAndBufferBoundaries() throws IOException {
        String prefix = "[{\"address\":{\"city\":\"";
        for (int end : new int[] {256, 256 + 8192, 256 + 16384}) {
            for (int adjustment = -8; adjustment < 8; adjustment++) {
                String city = "a".repeat(end - prefix.length() + adjustment) + "🍎,]\\\"\\\\";
                String text = prefix + city + "\"}},{\"address\":null}]";
                var contacts = new ArrayList<ContactsReader.Contact>();
                ContactsReader.forEach(new ByteArrayInputStream(bytes(text)), contacts::add);
                assertEquals(ContactsReader.read(bytes(text)), contacts);
            }
        }
    }

    @Test
    public void appliesReadLimitsToSkippedContent() {
        String json = "[{\"address\":null,\"skip\":[0,1]}]";
        var limits = new JsonReadLimits(3, 10, 1);
        var expected = assertThrows(JsonReadException.class, () -> ContactsReader.read(bytes(json), limits));
        var actual = assertThrows(JsonReadException.class, () ->
                ContactsReader.forEach(chunks(json), limits, 64, item -> fail()));
        compare(expected, actual);
        assertEquals("/0/skip/1", actual.getPointer());
    }

    @Test
    public void checksEncodedItemSizeAndArrayLimits() throws IOException {
        String item = "{\"🍎\":1}";
        int size = bytes(item).length;
        PricesReader.forEach(chunks("[  " + item + "  ]"), JsonReadLimits.DEFAULT, size, value -> {});
        PricesReader.forEach(chunks("[  " + item + "  ]", 64), JsonReadLimits.DEFAULT, size, value -> {});
        var large = assertThrows(JsonReadException.class, () -> PricesReader.forEach(
                chunks("[  " + item + "  ]"), JsonReadLimits.DEFAULT, size - 1, value -> fail()));
        assertEquals(Code.MAX_ITEM_BYTES, large.getCode());
        assertEquals("/0", large.getPointer());
        assertEquals(3 + size - 1, large.getByteOffsetLong());
        var buffered = assertThrows(JsonReadException.class, () -> PricesReader.forEach(
                chunks("[  " + item + "  ]", 64), JsonReadLimits.DEFAULT, size - 1, value -> fail()));
        compare(large, buffered);
        assertThrows(IllegalArgumentException.class, () ->
                ScoresReader.forEach(chunks("[]"), JsonReadLimits.DEFAULT, 0, value -> fail()));

        var scores = new ArrayList<Long>();
        var limit = assertThrows(JsonReadException.class, () -> ScoresReader.forEach(
                chunks("[5,10]"), new JsonReadLimits(1, 10, 1), 2, scores::add));
        assertEquals(Code.MAX_ITEMS, limit.getCode());
        assertEquals("/1", limit.getPointer());
        assertEquals(List.of(5L), scores);
        var depth = assertThrows(JsonReadException.class, () -> PricesReader.forEach(
                chunks("[{}]"), new JsonReadLimits(1, 10, 1), 2, value -> fail()));
        assertEquals(Code.DEPTH, depth.getCode());
    }

    @Test
    public void reportsDocumentLocationsAndKeepsEarlierCallbacks() {
        for (String text : List.of("[2]", "[]", "[5,6]", "[5,10,5,0]", "[5] 1", "[5,]", "[5 0]", "[5", "{}")) {
            var values = new ArrayList<Long>();
            var expected = assertThrows(JsonReadException.class, () -> ScoresReader.read(bytes(text)));
            var actual = assertThrows(JsonReadException.class, () -> ScoresReader.forEach(chunks(text), values::add));
            compare(expected, actual);
            int count = switch (text) {
                case "[5,10,5,0]" -> 3;
                case "[5,6]", "[5] 1", "[5,]" -> 1;
                default -> 0;
            };
            assertEquals(text, count, values.size());
        }
        for (String item : List.of("{}", "{\"address\":{\"city\":true}}", "{\"address\":{\"city\":\"a\\q\"}}",
                "{\r\n \"address\": {\n \"city\": false}}", "{\"address\":null,\"address\":null}")) {
            String text = "[{\"address\":{\"city\":\"東京 🍎\"}},\r\n  " + item + "]";
            var expected = assertThrows(JsonReadException.class, () -> ContactsReader.read(bytes(text)));
            var actual = assertThrows(JsonReadException.class, () -> ContactsReader.forEach(chunks(text), c -> {}));
            compare(expected, actual);
        }
    }

    @Test
    public void sessionKeepsResultsIndependentAcrossDocuments() throws IOException {
        JsonArraySession<ContactsReader.Contact> contacts = ContactsReader.newSession();
        String text = "[{\"address\":{\"city\":\"東京 🍎\"}},null]";
        var saved = new ArrayList<ContactsReader.Contact>();
        contacts.forEach(chunks(text), saved::add);
        contacts.forEach(chunks("null"), item -> fail());
        contacts.forEach(chunks("[]"), item -> fail());
        contacts.forEach(chunks(text.replace("東京", "Zürich"), 256), item -> {});
        assertEquals(ContactsReader.read(bytes(text)), saved);

        JsonArraySession<Map<String, BigDecimal>> prices = PricesReader.newSession();
        String values = "[{\"a\":1.200,\"b\":3.45e-7},{}]";
        var maps = new ArrayList<Map<String, BigDecimal>>();
        prices.forEach(chunks(values), maps::add);
        prices.forEach(chunks("[{\"a\":0.00999}]"), item -> {});
        assertEquals(PricesReader.read(bytes(values)), maps);
        assertThrows(UnsupportedOperationException.class, () -> maps.get(0).clear());
    }

    @Test
    public void sessionResetsLocationsAndCallbacksAfterEveryFailure() throws IOException {
        var session = ContactsReader.newSession();
        String valid = "{\"address\":{\"city\":\"" + "é".repeat(5000) + "\"}}";
        String prefix = "[null,\r\n" + valid + ",\r\n";
        for (String end : List.of("false]", "{\"address\":{\"city\":\"\\q\"}}]", "{\"address\":null}] extra")) {
            String input = prefix + end;
            var expected = assertThrows(JsonReadException.class, () -> ContactsReader.read(bytes(input)));
            for (int size : new int[] {1, 23, 8192}) {
                var delivered = new ArrayList<ContactsReader.Contact>();
                var error = assertThrows(JsonReadException.class, () ->
                        session.forEach(chunks(input, size), delivered::add));
                compare(expected, error);
                assertEquals(end.endsWith("extra") ? 3 : 2, delivered.size());
                var next = assertThrows(JsonReadException.class, () ->
                        session.forEach(chunks("[false]"), item -> fail()));
                compare(assertThrows(JsonReadException.class, () -> ContactsReader.read(bytes("[false]"))), next);
                session.forEach(chunks("[null]"), delivered::add);
                assertNull(delivered.get(delivered.size() - 1));
            }
        }
    }

    @Test
    public void sessionAppliesFixedLimitsToEveryCall() throws IOException {
        var scores = ScoresReader.newSession(new JsonReadLimits(1, 10, 2), 2);
        for (int size : new int[] {1, 64}) {
            var accepted = new ArrayList<Long>();
            var oversized = assertThrows(JsonReadException.class, () ->
                    scores.forEach(chunks("[5,0.0]", size), accepted::add));
            assertEquals(Code.MAX_ITEM_BYTES, oversized.getCode());
            assertEquals(5, oversized.getByteOffset());
            assertEquals("/1", oversized.getPointer());
            assertEquals(List.of(5L), accepted);
            assertEquals(Code.MAX_ITEMS, assertThrows(JsonReadException.class, () ->
                    scores.forEach(chunks("[5,0,10]", size), ignored -> {})).getCode());
            assertEquals(Code.MIN_ITEMS, assertThrows(JsonReadException.class, () ->
                    scores.forEach(chunks("[]", size), ignored -> fail())).getCode());
            scores.forEach(chunks("[10,0]", size), accepted::add);
            assertEquals(List.of(5L, 10L, 0L), accepted);
        }
        var contacts = ContactsReader.newSession(new JsonReadLimits(3, 10, 1), 128);
        String input = "[{\"address\":null,\"skip\":[true,null]}]";
        var limit = assertThrows(JsonReadException.class, () ->
                contacts.forEach(chunks(input), ignored -> fail()));
        assertEquals(Code.MAX_ITEMS, limit.getCode());
        assertEquals("/0/skip/1", limit.getPointer());
    }

    @Test
    public void sessionRejectsInvalidArgumentsBeforeReadingAndRecovers() throws IOException {
        assertThrows(NullPointerException.class, () -> ScoresReader.newSession(null, 10));
        for (int limit : new int[] {0, -1}) {
            assertThrows(IllegalArgumentException.class, () -> ScoresReader.newSession(JsonReadLimits.DEFAULT, limit));
        }
        var session = ScoresReader.newSession();
        var input = chunks("[5]");
        assertThrows(NullPointerException.class, () -> session.forEach(null, item -> fail()));
        assertThrows(NullPointerException.class, () -> session.forEach(input, null));
        var scores = new ArrayList<Long>();
        session.forEach(input, scores::add);
        assertEquals(List.of(5L), scores);
    }

    @Test
    public void sessionReleasesTheStreamAfterCallbackAndIoFailures() throws IOException {
        var session = ScoresReader.newSession();
        var failure = new IOException("source");
        var broken = new InputStream() {
            @Override
            public int read() throws IOException {
                throw failure;
            }
        };
        assertSame(failure, assertThrows(IOException.class, () -> session.forEach(broken, item -> fail())));
        var stop = new IllegalStateException("stop");
        assertSame(stop, assertThrows(IllegalStateException.class, () ->
                session.forEach(chunks("[0,5,10]", 256), item -> { throw stop; })));
        var scores = new ArrayList<Long>();
        session.forEach(chunks("[10]"), scores::add);
        assertEquals(List.of(10L), scores);
    }

    @Test
    public void sessionRejectsRecursiveAndConcurrentReadsWithoutTouchingTheirStreams() throws Exception {
        var session = ScoresReader.newSession();
        var nested = chunks("[0]");
        var concurrent = chunks("[5]");
        var entered = new CountDownLatch(1);
        var resume = new CountDownLatch(1);
        var executor = Executors.newSingleThreadExecutor();
        try {
            var first = executor.submit(() -> {
                var items = new ArrayList<Long>();
                session.forEach(chunks("[10,5]"), item -> {
                    items.add(item);
                    if (item == 10L) {
                        assertThrows(IllegalStateException.class, () -> session.forEach(nested, ignored -> fail()));
                        entered.countDown();
                        try {
                            assertTrue(resume.await(10, TimeUnit.SECONDS));
                        } catch (InterruptedException interrupted) {
                            Thread.currentThread().interrupt();
                            throw new AssertionError(interrupted);
                        }
                    }
                });
                return items;
            });
            assertTrue(entered.await(10, TimeUnit.SECONDS));
            assertThrows(IllegalStateException.class, () -> session.forEach(concurrent, ignored -> fail()));
            resume.countDown();
            assertEquals(List.of(10L, 5L), first.get(10, TimeUnit.SECONDS));
        } finally {
            resume.countDown();
            executor.shutdownNow();
        }
        var scores = new ArrayList<Long>();
        session.forEach(nested, scores::add);
        session.forEach(concurrent, scores::add);
        assertEquals(List.of(0L, 5L), scores);
    }

    private static void compare(JsonReadException expected, JsonReadException actual) {
        assertEquals(expected.getCode(), actual.getCode());
        assertEquals(expected.getPointer(), actual.getPointer());
        assertEquals(expected.getByteOffset(), actual.getByteOffsetLong());
        assertEquals(expected.getLine(), actual.getLineLong());
        assertEquals(expected.getColumn(), actual.getColumnLong());
        assertEquals(expected.getExpectedType(), actual.getExpectedType());
        assertEquals(expected.getActualType(), actual.getActualType());
    }

    @Test
    public void stopsImmediatelyAndPropagatesFailures() {
        var stop = new IllegalStateException();
        var input = chunks("[5,10]");
        assertSame(stop, assertThrows(IllegalStateException.class, () ->
                ScoresReader.forEach(input, value -> { throw stop; })));
        var consumerFailure = assertThrows(JsonReadException.class, () -> ScoresReader.read(bytes("[6]")));
        assertSame(consumerFailure, assertThrows(JsonReadException.class, () ->
                ScoresReader.forEach(chunks("[0,5]"), value -> { throw consumerFailure; })));
        var failure = new IOException();
        var source = new InputStream() {
            int index;
            public int read() throws IOException {
                if (index == 3) {
                    throw failure;
                }
                return "[0,".charAt(index++);
            }
        };
        var scores = new ArrayList<Long>();
        assertSame(failure, assertThrows(IOException.class, () -> ScoresReader.forEach(source, scores::add)));
        assertEquals(List.of(0L), scores);
    }
}
