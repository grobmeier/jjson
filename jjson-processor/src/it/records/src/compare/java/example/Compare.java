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
import java.math.BigDecimal;

import static de.grobmeier.jjson.stream.JsonReadException.Code.*;
import static de.grobmeier.jjson.stream.JsonReadLimits.DEFAULT;
import static java.nio.charset.StandardCharsets.UTF_8;

public class Compare {
    public static void main(String[] args) {
        String start = "{\"version\":\"1\",\"name\":\"lib\"";
        String key = ",\"bom-ref\":\"c1\"";
        String extra = ",\"extra\":[{\"active\":true}]";
        String escaped = key.replace("-", "\\u002d");
        for (String text : new String[]{start + extra + key + "}", start + escaped + "}"}) {
            byte[] bytes = text.getBytes(UTF_8);
            var expected = SchemaReader.read(bytes);
            Component actual = ComponentReader.read(bytes, DEFAULT);
            if (!actual.equals(new Component(expected.reference(), expected.name(), expected.version()))) {
                throw new AssertionError(actual);
            }
        }
        compare(start + "}", DEFAULT, REQUIRED, "/bom-ref", 27);
        compare(start + ",\"bom-ref\":null}", DEFAULT, TYPE, "/bom-ref", 38);
        compare(start + key + escaped + "}", DEFAULT, DUPLICATE, "/bom-ref", 43);
        compare(start + key + ",\"extra\":[1,]}", DEFAULT, SYNTAX, "/extra/1", 54);
        compare(start + extra + key + "}", new JsonReadLimits(1, 100, 10), DEPTH, "/extra", 36);
        compare(start + extra + key + "}", new JsonReadLimits(3, 100, 0), MAX_ITEMS, "/extra/0", -1);
        compare(start + key + "}", new JsonReadLimits(3, 6, 10), MAX_LENGTH, "", -1);
        compare(start + key + "} false", DEFAULT, SYNTAX, "", -1);
        checkScalars();
        System.out.println("Record and schema readers agree. Constructor checks passed.");
    }

    private static void compare(String text, JsonReadLimits limits, JsonReadException.Code code,
            String pointer, long offset) {
        byte[] bytes = text.getBytes(UTF_8);
        var schema = failure(() -> SchemaReader.read(bytes, limits));
        var record = failure(() -> ComponentReader.read(bytes, limits));
        if (record.getCode() != code || !pointer.equals(record.getPointer())
                || (offset >= 0 && record.getByteOffsetLong() != offset)
                || record.getCode() != schema.getCode() || !record.getPointer().equals(schema.getPointer())
                || record.getByteOffsetLong() != schema.getByteOffsetLong()
                || record.getColumnLong() != schema.getColumnLong() || record.getLineLong() != schema.getLineLong()) {
            throw new AssertionError(record.getCode() + " at " + record.getPointer(), record);
        }
    }

    private static void checkScalars() {
        String json = """
                {"active":true,"optionalFlag":false,"count":2,"price":1.230e1,"réf/~":9223372036854775807}
                """;
        var value = ScalarsReader.read(json.getBytes(UTF_8));
        if (value.id() != Long.MAX_VALUE || value.count() != 2 || value.optionalFlag() || !value.active()
                || !value.price().equals(new BigDecimal("12.30"))) {
            throw new AssertionError(value);
        }
        var range = failure(() -> ScalarsReader.read(json.replace("5807", "5808").getBytes(UTF_8)));
        if (range.getCode() != INTEGER_RANGE || !"/réf~1~0".equals(range.getPointer())) {
            throw new AssertionError(range);
        }
        var explicitNull = failure(() -> ScalarsReader.read(json.replace("false", "null").getBytes(UTF_8)));
        if (explicitNull.getCode() != TYPE || !"/optionalFlag".equals(explicitNull.getPointer())) {
            throw new AssertionError(explicitNull);
        }
        try {
            ScalarsReader.read(json.replace(":2,", ":-1,").getBytes(UTF_8));
            throw new AssertionError("Expected the constructor to reject the count");
        } catch (IllegalArgumentException ex) {
            if (ex != Scalars.FAILURE) {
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
