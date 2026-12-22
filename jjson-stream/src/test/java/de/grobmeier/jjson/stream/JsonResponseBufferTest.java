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
import java.util.Arrays;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.Test;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.Assert.*;

public class JsonResponseBufferTest {
    private static final class Body extends JsonResponseBuffer {
        Body(int max, int hint) {
            super(max, hint);
        }

        Body array(List<Map<String, Object>> values) {
            beginArray();
            int index = 0;
            for (var value : values) {
                element(index++);
                dynamicObject(value);
            }
            endArray();
            return this;
        }
    }

    @Test
    public void reuseAcrossMapsPreservesEscapingKeysDepthAndOrderAfterGrowth() {
        String key = "a<&🚲\"";
        var first = new LinkedHashMap<String, Object>();
        first.put("v", Map.of(key, Long.MIN_VALUE));
        first.put("gap", "é".repeat(3000));
        var last = new LinkedHashMap<String, Object>();
        last.put("v", Map.of(key, Long.MAX_VALUE));
        last.put("empty", null);
        var values = List.<Map<String,Object>>of(first, Map.of("v", Map.of(key, true)), last, first);
        var expected = DynamicJson.DEFAULT.write(values);
        assertArrayEquals(expected, new Body(expected.length, 64).array(values).toByteArray());
        assertThrows(IllegalArgumentException.class, () -> new Body(expected.length - 1, 64).array(values));
        var dup = new IdentityHashMap<String, Object>();
        dup.put(new String("a"), 1);
        dup.put(new String("a"), 2);
        assertThrows(IllegalArgumentException.class, () -> new Body(65536, 64).array(List.of(first, dup)));
        last.put("back", List.of(last));
        assertThrows(IllegalArgumentException.class, () -> new Body(65536, 64).array(List.of(first, last)));
    }

    @Test
    public void onlyClearedPrivateArraysCanBeReused() throws IOException {
        var first = new Body(65536, 8192);
        first.scalar("private".repeat(500));
        byte[] scratch = first.output;
        byte[] expected = first.toByteArray();
        assertThrows(IOException.class, () -> first.sendTo(new OutputStream() {
            @Override public void write(int b) { fail("Unexpected partial write"); }
            @Override public void write(byte[] buffer, int start, int count) throws IOException {
                assertNotSame(scratch, buffer);
                assertArrayEquals(expected, Arrays.copyOfRange(buffer, start, start + count));
                var inner = new Body(65536, 64);
                assertSame(scratch, inner.output);
                assertArrayEquals(new byte[scratch.length], inner.output);
                inner.scalar("inner".repeat(500));
                inner.sendTo(OutputStream.nullOutputStream());
                assertArrayEquals(expected, Arrays.copyOfRange(buffer, start, start + count));
                throw new IOException("send failed");
            }
        }));
        var retry = new ByteArrayOutputStream();
        first.sendTo(retry);
        assertArrayEquals(expected, retry.toByteArray());
        var after = new Body(65536, 64);
        assertNotSame(first.output, after.output);
        assertArrayEquals(new byte[after.output.length], after.output);
    }

    @Test
    public void cachedStorageCannotChangeALaterByteLimit() throws IOException {
        var first = new Body(65536, 8192);
        first.scalar("large".repeat(500));
        first.sendTo(OutputStream.nullOutputStream());
        var small = new Body(4, 64);
        small.scalar("é");
        var sink = new ByteArrayOutputStream();
        small.sendTo(sink);
        assertEquals("\"é\"", sink.toString(UTF_8));
        assertThrows(IllegalArgumentException.class, () -> new Body(4, 64).scalar("éx"));
    }

    @Test
    public void stringAndIntegerLimitsApplyAfterPlainRuns() {
        var codec = new DynamicJson(2048, new JsonReadLimits(8, 6, 8), 8, 3);
        assertEquals("\"ab🚲cd\\u003c\"", codec.writeString("ab🚲cd<"));
        assertThrows(IllegalArgumentException.class, () -> codec.write("ab🚲cd<x"));
        assertThrows(IllegalArgumentException.class, () -> codec.write("ab🚲cd\ud800"));
        for (Number n : List.of((byte) -99, (short) 100, -99, 999L)) {
            assertEquals(n.toString(), codec.writeString(n));
        }
        assertThrows(IllegalArgumentException.class, () -> codec.write(-100L));
        assertThrows(IllegalArgumentException.class, () -> codec.write(1000));
    }
}
