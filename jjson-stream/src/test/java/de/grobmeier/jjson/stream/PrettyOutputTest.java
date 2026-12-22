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
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.Test;
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.Assert.*;

public class PrettyOutputTest {
    record Report(String title, List<?> items) {}
    private static JsonOutputs outputs(DynamicJson config) {
        return JsonOutputs.builder(config)
                .register(Report.class, f -> f.field("subject", Report::title).field("rows",Report::items))
                .build();
    }

    @Test public void compactStaysTheDefault() throws IOException {
        var config = DynamicJson.DEFAULT;
        var compact = outputs(config);
        var pretty = compact.pretty();
        var input = Map.of("export", List.of(new Report("one\n行",List.of(Map.of(),List.of())),new Report(null,null)));
        String expected = """
                {
                  "export": [
                    {
                      "subject": "one\\n行",
                      "rows": [
                        {},
                        []
                      ]
                    },
                    {
                      "subject": null,
                      "rows": null
                    }
                  ]
                }""";
        assertEquals(expected,pretty.writeString(input));
        assertEquals(expected,config.pretty().writeString(config.read(pretty.write(input))));
        assertSame(pretty,pretty.pretty());
        assertEquals("{\"export\":[{\"subject\":\"one\\n行\",\"rows\":[{},[]]},{\"subject\":null,\"rows\":null}]}",
                compact.writeString(input));
        var out = new ByteArrayOutputStream();
        pretty.writeTo(input,out);
        assertArrayEquals(expected.getBytes(UTF_8),out.toByteArray());
        assertEquals("null",config.pretty().writeString(null));
        assertEquals("[]",config.pretty().writeString(List.of()));
        assertEquals("{}",config.pretty().writeString(Map.of()));
    }

    @Test public void indentationCountsTowardByteLimitAndFailsBeforeWriting() throws IOException {
        var item = new Report("é🕐",List.of(1,2));
        byte[] expected = outputs(DynamicJson.DEFAULT).pretty().write(item);
        var out = new ByteArrayOutputStream();
        var fit = outputs(new DynamicJson(expected.length,JsonReadLimits.DEFAULT,2,2));
        fit.pretty().writeTo(item,out);
        assertArrayEquals(expected,out.toByteArray());
        var shortLimit = outputs(new DynamicJson(expected.length-1,JsonReadLimits.DEFAULT,2,2));
        assertTrue(shortLimit.write(item).length < expected.length);
        out.reset();
        assertThrows(IllegalArgumentException.class, () -> shortLimit.pretty().writeTo(item,out));
        assertThrows(IllegalArgumentException.class, () -> shortLimit.pretty().write(item));
        assertEquals(0,out.size());
        for (int n=1;n<expected.length;n++) {
            var smaller = outputs(new DynamicJson(n,JsonReadLimits.DEFAULT,2,2)).pretty();
            assertThrows(IllegalArgumentException.class,()->smaller.writeTo(item,out));
            assertEquals(0,out.size());
        }
    }

    @Test public void sameModelContainerAndScalarRulesInBothModes() {
        var config = new DynamicJson(2048,new JsonReadLimits(2,7,2),2,3);
        var writer = outputs(config);
        List<Object> bad = new ArrayList<>();
        bad.add(new Report("12345678", List.of()));
        bad.add(new Report("x", List.of(1,2,3)));
        bad.add(new Report("x", List.of(1000)));
        bad.add(new Report("x", List.of(List.of(1))));
        bad.add(new Report("x", List.of(Double.NaN)));
        bad.add(new Report("x", List.of(new Object())));
        bad.add(Map.of("a",1,"b",2,"c",3));
        bad.add("\ud800");
        bad.add(bad);
        for (var codec : List.of(writer,writer.pretty(),config.pretty())) {
            for (var value : bad) {
                var out = new ByteArrayOutputStream();
                assertThrows(IllegalArgumentException.class, () -> codec.writeTo(value,out));
                assertEquals(0,out.size());
            }
        }
        var good = new Report("é",List.of(999,0));
        assertEquals(config.read(writer.write(good)),config.read(writer.pretty().write(good)));
    }

    @Test public void prettyHandlesMaximumDepthWithoutRecursion() {
        var json = DynamicJson.DEFAULT;
        var input = json.read(("[".repeat(128)+"true"+"]".repeat(128)).getBytes(UTF_8));
        assertArrayEquals(json.write(input),json.write(json.read(json.pretty().write(input))));
        assertThrows(IllegalArgumentException.class, () -> json.pretty().write(List.of(input)));
    }
}
