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

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;
import org.junit.Test;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.Assert.*;

public class StreamingOutputTest {
    record Document(Object rows) {}
    record Row(int index, String label) {}

    private static JsonOutputs outputs(DynamicJson config) {
        return JsonOutputs.builder(config)
                .register(Document.class, f -> f.field("entries", Document::rows))
                .register(Row.class, f -> f.field("id", Row::index).field("label", Row::label))
                .build();
    }

    private static final JsonOutputs JSON = outputs(DynamicJson.DEFAULT);

    private static byte[] stream(JsonOutputs codec, Object value) throws IOException {
        var out = new ByteArrayOutputStream() {
            @Override public void flush() { fail("Unexpected flush"); }
            @Override public void close() { fail("Unexpected close"); }
        };
        codec.streamTo(value, out);
        return out.toByteArray();
    }

    @Test public void chunksMatchBufferedBytesAndStayLocalToOneCall() throws IOException {
        var config = new DynamicJson(1 << 20, JsonReadLimits.DEFAULT, 10, 10000);
        for (var codec : List.of(outputs(config), outputs(config).pretty())) {
            var rows = new ArrayList<Object>();
            for (int i = 0; i < 32; i++) {
                rows.add("x".repeat(8192 - i) + "🚲\n<\u2028\\é");
                rows.add(Map.of("label", "y".repeat(67), "value", Long.MIN_VALUE));
            }
            rows.add(null);
            rows.add(BigInteger.TEN.pow(9100));
            rows.add("🚲".repeat(9000));
            var expected = codec.write(new Document(rows));
            class Sink extends ByteArrayOutputStream {
                byte[] chunk;
                int writes;

                @Override public void write(int b) { fail("Expected bulk writes"); }
                @Override public void write(byte[] bytes, int start, int count) {
                    assertTrue(count > 0 && bytes.length <= 8192);
                    if (writes++ > 0) assertSame(chunk, bytes);
                    chunk = bytes;
                    super.write(bytes, start, count);
                }
            }
            var received = new Sink();
            codec.streamTo(new Document(rows.iterator()), received);
            assertTrue(received.writes > 2);
            var prior = received.chunk.clone();
            var another = new Sink();
            codec.streamTo(new Document(List.of("next")), another);
            assertNotSame(received.chunk, another.chunk);
            assertArrayEquals(prior, received.chunk);
            assertArrayEquals(expected, received.toByteArray());
            assertArrayEquals(codec.write(null), stream(codec, null));
            assertArrayEquals(codec.write(List.of()), stream(codec, Collections.emptyIterator()));
            assertArrayEquals(codec.write(List.of(List.of(1))), stream(codec, List.of(List.of(1).iterator()).iterator()));
        }
    }

    @Test public void totalLimitIncludesEscapingAndIndentationAcrossChunks() throws IOException {
        var rows = Collections.nCopies(300, new Row(123, "🚲\n<" + "k".repeat(40)));
        var expected = JSON.pretty().write(new Document(rows));
        for (int n : new int[]{8191, 8192, 8193, 16384, expected.length - 1, expected.length}) {
            var codec = outputs(new DynamicJson(n, JsonReadLimits.DEFAULT, 4, 3)).pretty();
            var out = new ByteArrayOutputStream();
            if (n == expected.length) {
                codec.streamTo(new Document(rows.iterator()), out);
                assertArrayEquals(expected, out.toByteArray());
            } else {
                assertThrows(IllegalArgumentException.class, () -> codec.streamTo(new Document(rows.iterator()), out));
                assertTrue(out.size() <= n);
                assertArrayEquals(Arrays.copyOf(expected, out.size()), out.toByteArray());
            }
        }
        var target = new ByteArrayOutputStream();
        assertThrows(IllegalArgumentException.class, () -> JSON.writeTo(new Document(rows.iterator()), target));
        assertEquals(0, target.size());
        assertThrows(IllegalArgumentException.class, () -> DynamicJson.DEFAULT.write(rows.iterator()));
    }

    @Test public void existingLimitsApplyToNestedIteratorsAndMaps() throws IOException {
        var codec = JsonOutputs.builder(new DynamicJson(100, new JsonReadLimits(2, 1, 2), 1, 2)).build();
        var values = List.of("🚲", 12);
        assertArrayEquals(codec.write(Map.of("x", values)), stream(codec, Map.of("x", values.iterator())));
        var duplicate = new IdentityHashMap<String,Object>();
        duplicate.put(new String("a"), 1);
        duplicate.put(new String("a"), 2);
        assertThrows(IllegalArgumentException.class, () -> stream(JSON, duplicate));
        // A self-referencing iterator must fail before reading another element.
        var self = new Iterator<Object>() {
            @Override public boolean hasNext() { return true; }
            @Override public Object next() { return this; }
        };
        assertThrows(IllegalArgumentException.class, () -> stream(JSON, self));
        for (Object bad : List.of(List.of(List.of(List.of(1))).iterator(), "xx", 123, Map.of("a", 1, "b", 2),
                List.of(1, 2, 3).iterator(), Double.NaN, new Object(), "\ud800", Map.of(1, 2))) {
            assertThrows(IllegalArgumentException.class, () -> stream(codec, bad));
        }
    }

    @Test public void lazyReadsStopOnTransportOrValidationFailure() {
        var calls = new AtomicInteger();
        var values = IntStream.range(0, 100000).mapToObj(i -> {
            calls.incrementAndGet();
            return new Row(i, "large".repeat(80));
        }).iterator();
        var error = new IOException("closed");
        var sink = new OutputStream() {
            @Override public void write(int b) throws IOException { throw error; }
        };
        assertSame(error, assertThrows(IOException.class, () -> JSON.streamTo(new Document(values), sink)));
        assertTrue(calls.get() > 0 && calls.get() < 100);
        var codec = outputs(new DynamicJson(65536, new JsonReadLimits(4, 4096, 2), 5, 6));
        var items = new Iterator<Integer>() {
            int count;
            @Override public boolean hasNext() { return true; }
            @Override public Integer next() { return ++count; }
        };
        assertThrows(IllegalArgumentException.class, () -> stream(codec, items));
        assertEquals(2, items.count);
    }

    @Test public void lateFailuresLeaveAPrefixAndDoNotPoisonTheNextWrite() throws IOException {
        var error = new UncheckedIOException(new IOException("source"));
        var lazy = IntStream.range(0, 2000).mapToObj(i -> {
            if (i == 1000) throw error;
            return new Row(i, "data");
        }).iterator();
        var out = new ByteArrayOutputStream();
        assertSame(error, assertThrows(UncheckedIOException.class, () -> JSON.streamTo(lazy, out)));
        assertTrue(out.size() > 0);
        out.reset();
        var invalid = List.of("a".repeat(20000), Double.POSITIVE_INFINITY);
        assertThrows(IllegalArgumentException.class, () -> JSON.writeTo(invalid, out));
        assertEquals(0, out.size());
        assertThrows(IllegalArgumentException.class, () -> JSON.streamTo(invalid.iterator(), out));
        assertTrue(out.size() > 0);
        assertEquals("[1]", new String(stream(JSON, List.of(1).iterator()), UTF_8));
    }

    @Test public void concurrentCallsShareOnlyConfiguration() throws Exception {
        var pool = Executors.newFixedThreadPool(4);
        try {
            var runs = IntStream.range(0, 24).mapToObj(n -> pool.submit(() -> {
                var rows = Collections.nCopies(400, new Row(n, "a".repeat(50)));
                assertArrayEquals(JSON.write(rows), stream(JSON, rows.iterator()));
                return true;
            })).toList();
            for (var run : runs) assertTrue(run.get());
        } finally {
            pool.shutdownNow();
        }
    }
}
