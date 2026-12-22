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

import de.grobmeier.jjson.stream.JsonReadException;
import de.grobmeier.jjson.stream.JsonReadLimits;
import example.nested.Part;
import java.math.BigDecimal;
import java.util.List;

import static de.grobmeier.jjson.stream.JsonReadException.Code.*;
import static de.grobmeier.jjson.stream.JsonReadLimits.DEFAULT;
import static java.nio.charset.StandardCharsets.UTF_8;

public class NestedCompare {
    public static void main(String[] args) {
        String first = """
                {"tags":["café","café"],"bom-ref":"c1","extra":[{"a":true}]}""";
        String last = """
                {"bom-ref":"c2","tags":[]}""";
        String prefix = "{\"metadata\":{\"timestamp\":\"now\"},\"components\":[";
        String both = prefix + first + "," + last + "]}";
        values(both);
        values(prefix + "]}");
        values(both.replace("bom-ref", "bom\\u002dref"));
        compare(prefix + first + ",{\"tags\":[]}]}", DEFAULT, REQUIRED, "/components/1/bom-ref");
        compare(prefix + "{\"bom-ref\":\"1\",\"bom-ref\":\"2\",\"tags\":[]}]}", DEFAULT,
                DUPLICATE, "/components/0/bom-ref");
        compare(prefix + "null]}", DEFAULT, TYPE, "/components/0");
        compare(prefix + "{\"bom-ref\":\"1\",\"tags\":[null]}]}", DEFAULT, TYPE, "/components/0/tags/0");
        compare(both.replace("\"tags\":[]", "\"tags\":null"), DEFAULT, TYPE, "/components/1/tags");
        compare(both.replace("{\"timestamp\":\"now\"}", "null"), DEFAULT, TYPE, "/metadata");
        compare(both, new JsonReadLimits(3, 100, 8), DEPTH, "/components/0/tags");
        compare(both, new JsonReadLimits(10, 100, 1), MAX_ITEMS, "/components/0/tags/1");
        compare(both.replace("café", "length limit"), new JsonReadLimits(8, 10, 8),
                MAX_LENGTH, "/components/0/tags/0");
        compare(both, new JsonReadLimits(4, 100, 8), DEPTH, "/components/0/extra/0");
        compare(both.replace("true", "[1,]"), DEFAULT, SYNTAX, "/components/0/extra/0/a/1");
        checkTypes();
        System.out.println("Nested record values, diagnostics, limits and constructors passed.");
    }

    private static void values(String text) {
        byte[] bytes = text.getBytes(UTF_8);
        var schema = BomSchemaReader.read(bytes);
        var expected = new Bom(new Bom.Metadata(schema.metadata().timestamp()), schema.components().stream()
                .map(item -> new Bom.Component(item.reference(), item.tags())).toList());
        if (!expected.equals(BomReader.read(bytes, DEFAULT))) {
            throw new AssertionError(text);
        }
    }

    private static void compare(String text, JsonReadLimits limits, JsonReadException.Code code, String pointer) {
        byte[] bytes = text.getBytes(UTF_8);
        var schema = failure(() -> BomSchemaReader.read(bytes, limits));
        var record = failure(() -> BomReader.read(bytes, limits));
        if (record.getCode() != code || !pointer.equals(record.getPointer())
                || record.getCode() != schema.getCode() || !record.getPointer().equals(schema.getPointer())
                || record.getByteOffsetLong() != schema.getByteOffsetLong()
                || record.getLineLong() != schema.getLineLong() || record.getColumnLong() != schema.getColumnLong()) {
            throw new AssertionError(record.getCode() + " at " + record.getPointer(), record);
        }
    }

    private static void checkTypes() {
        String json = """
                {"first":{"réf/~":"a","flags":[true,false],"values":[1.20]},
                 "parts":[{"réf/~":"b","flags":[],"values":[]}],"ids":[2,1,2],
                 "local":{"bom-ref":"c","name":"lib","version":"1"},"other":{"active":true}}
                """;
        var value = InventoryReader.read(json.getBytes(UTF_8));
        if (!value.first().reference().equals("a") || !value.first().flags().equals(List.of(true, false))
                || !value.first().values().equals(List.of(new BigDecimal("1.20")))
                || !value.parts().get(0).reference().equals("b") || !value.ids().equals(List.of(2L, 1L, 2L))
                || !value.local().reference().equals("c") || !value.other().active()) {
            throw new AssertionError(value);
        }
        var error = failure(() -> InventoryReader.read(json.replace("\"b\"", "null").getBytes(UTF_8)));
        if (error.getCode() != TYPE || !"/parts/0/réf~1~0".equals(error.getPointer())) {
            throw new AssertionError(error);
        }
        try {
            InventoryReader.read(json.replace("\"b\"", "\"\"").getBytes(UTF_8));
            throw new AssertionError("Expected the nested constructor to reject an empty reference");
        } catch (IllegalArgumentException ex) {
            if (ex != Part.FAILURE) {
                throw ex;
            }
        }
    }

    private static JsonReadException failure(Runnable read) {
        try {
            read.run();
            throw new AssertionError("Expected a JSON read error");
        } catch (JsonReadException ex) {
            return ex;
        }
    }
}
