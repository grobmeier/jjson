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
import java.io.OutputStream;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.stream.IntStream;
import org.junit.Test;
import static org.junit.Assert.*;

public class WriterReuseTest {
    private static final DynamicJson JSON = DynamicJson.DEFAULT;
    record Label(String text) {}

    @Test public void outputAndLimitsAreIndependentAcrossCalls() {
        String longValue = "z".repeat(5000);
        byte[] earlier = JSON.write(longValue);
        var tiny = new DynamicJson(4, JsonReadLimits.DEFAULT, 3, 5);
        assertThrows(IllegalArgumentException.class, () -> tiny.write("aaa"));
        assertThrows(IllegalArgumentException.class, () -> tiny.write(10000));
        assertEquals("true",tiny.writeString(true));
        assertEquals(longValue,JSON.read(earlier));
        Arrays.fill(earlier,(byte)0);
        assertEquals(longValue,JSON.read(JSON.write(longValue)));
    }

    @Test public void reentrantAndConcurrentCallsDoNotShareDocuments() {
        var outputs = JsonOutputs.builder(JSON).register(Label.class,
                f -> f.field("nested", item -> JSON.writeString(List.of(item.text())))).build();
        IntStream.range(0,256).parallel().forEach(i -> {
            String text="id"+i+"\\🌎".repeat(i);
            var expected=Map.of("nested",JSON.writeString(List.of(text)));
            assertEquals(expected, JSON.read(outputs.write(new Label(text))));
        });
    }

    @Test public void destinationCannotModifyFutureDocuments() throws Exception {
        class Capture extends OutputStream {
            byte[] data;
            public void write(int b) { fail(); }
            public void write(byte[] b, int off, int len) { data = b; }
        }
        Capture out=new Capture();
        JSON.writeTo(List.of("first"),out);
        byte[] copy=out.data.clone();
        JSON.write("second");
        assertArrayEquals(copy,out.data);
    }

    @Test public void stringPrefixesMatchWithAndWithoutFastPath() throws Exception {
        var random = new Random(20261222);
        for (int i=0;i<1000;i++) {
            var text = new StringBuilder("v".repeat(random.nextInt(64)));
            for(int j=0;j<20;j++) {
                int cp = random.nextBoolean() ? random.nextInt(128) : random.nextInt(0x110000);
                if (cp < 0xd800 || cp > 0xdfff) text.appendCodePoint(cp);
            }
            String key = text.toString();
            var model = Map.of(key,List.of(key,"<>&\0\u2028\u2029"));
            byte[] data = JSON.write(model);
            assertEquals(model, JSON.read(data));
            var out = new ByteArrayOutputStream();
            JSON.writeTo(model, out);
            assertArrayEquals(data,out.toByteArray());
            var exact = new DynamicJson(data.length,JsonReadLimits.DEFAULT,1,16);
            assertArrayEquals(data,exact.write(model));
            var shortLimit = new DynamicJson(data.length-1,JsonReadLimits.DEFAULT,1,16);
            assertThrows(IllegalArgumentException.class,()->shortLimit.write(model));
        }
    }
}
