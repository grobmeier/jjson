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
import de.grobmeier.jjson.stream.JsonReadLimits;
import java.math.BigDecimal;
import java.util.List;

import static de.grobmeier.jjson.stream.JsonReadException.Code.*;
import static de.grobmeier.jjson.stream.JsonReadLimits.DEFAULT;
import static java.nio.charset.StandardCharsets.UTF_8;

public class UpdateCompare {
    private static final String BASE = "{\"bom-ref\":\"c1\",\"description\":null";
    private static final String PATCH = "{\"id\":\"a\",\"enabled\":false,\"original\":{\"rate/~\":null}";

    public static void main(String[] args) {
        values(BASE + "}", new ComponentUpdate("c1", null, null, new JsonField<>(false, null)));
        values(BASE + ",\"tags\":null}", new ComponentUpdate("c1", null, null, new JsonField<>(true, null)));
        values(BASE + ",\"tags\":[]}", new ComponentUpdate("c1", null, null, new JsonField<>(true, List.of())));
        values("""
                {"description":"lib","tags":["api","test"],"version":"1","bom-ref":"c1"}
                """, new ComponentUpdate("c1", "1", "lib", new JsonField<>(true, List.of("api", "test"))));
        compare("{\"description\":null}", DEFAULT, REQUIRED, "/bom-ref");
        compare("{\"bom-ref\":null,\"description\":null}", DEFAULT, TYPE, "/bom-ref");
        compare("{\"bom-ref\":\"c1\"}", DEFAULT, REQUIRED, "/description");
        compare(BASE + ",\"version\":null}", DEFAULT, TYPE, "/version");
        compare(BASE + ",\"description\":\"again\"}", DEFAULT, DUPLICATE, "/description");
        compare(BASE + ",\"tags\":null,\"tags\":[]}", DEFAULT, DUPLICATE, "/tags");
        compare(BASE + ",\"tags\":[null]}", DEFAULT, TYPE, "/tags/0");
        compare(BASE + ",\"tags\":[\"a\",\"b\"]}", new JsonReadLimits(2, 20, 1), MAX_ITEMS, "/tags/1");
        compare(BASE + ",\"tags\":[]}", new JsonReadLimits(1, 20, 1), DEPTH, "/tags");
        compare("null", DEFAULT, TYPE, "");
        checkWrappers();
        System.out.println("Optional keys, explicit nulls, presence and schema parity passed.");
    }

    private static void values(String text, ComponentUpdate expected) {
        byte[] bytes = text.getBytes(UTF_8);
        var schema = UpdateSchemaReader.read(bytes);
        var projected = new ComponentUpdate(schema.reference(), schema.version(), schema.description(), schema.tags());
        var record = ComponentUpdateReader.read(bytes);
        if (!expected.equals(record) || !projected.equals(record)) {
            throw new AssertionError(record);
        }
        if (record.tags().value() != null) {
            try {
                record.tags().value().add("another");
                throw new AssertionError("Expected an immutable tracked list");
            } catch (UnsupportedOperationException expectedFailure) {
                // Both empty and populated lists must be immutable.
            }
        }
    }

    private static void compare(String text, JsonReadLimits limits, JsonReadException.Code code, String pointer) {
        byte[] bytes = text.getBytes(UTF_8);
        var schema = failure(() -> UpdateSchemaReader.read(bytes, limits), code, pointer);
        var record = failure(() -> ComponentUpdateReader.read(bytes, limits), code, pointer);
        if (record.getByteOffsetLong() != schema.getByteOffsetLong()
                || record.getLineLong() != schema.getLineLong() || record.getColumnLong() != schema.getColumnLong()) {
            throw new AssertionError("Unexpected location for " + text, record);
        }
    }

    private static void checkWrappers() {
        var missing = readPatch(PATCH + "}");
        if (!missing.id().value().equals("a") || missing.count().isPresent() || missing.label() != null
                || missing.enabled().value() || missing.change().isPresent() || missing.original().rate() != null) {
            throw new AssertionError(missing);
        }
        var explicit = readPatch(PATCH.replace("false", "null") + ",\"change\":null,\"label\":null}");
        if (!explicit.enabled().isNull() || !explicit.change().isNull() || explicit.label() != null) {
            throw new AssertionError(explicit);
        }
        var updated = readPatch(PATCH + """
                ,"change":{"rate/~":1.20,"note":"new"},"count":0,"label":"ok"}
                """);
        if (!new JsonField<>(true, 0L).equals(updated.count()) || !"ok".equals(updated.label())
                || !new Patch.Details(new BigDecimal("1.20"), "new").equals(updated.change().value())) {
            throw new AssertionError(updated);
        }
        failure(() -> readPatch(PATCH.replace("\"id\":\"a\",", "") + "}"), REQUIRED, "/id");
        failure(() -> readPatch(PATCH.replace("\"a\"", "null") + "}"), TYPE, "/id");
        failure(() -> readPatch(PATCH.replace("\"enabled\":false,", "") + "}"), REQUIRED, "/enabled");
        failure(() -> readPatch(PATCH + ",\"count\":null}"), TYPE, "/count");
        failure(() -> readPatch(PATCH + ",\"change\":{}}"), REQUIRED, "/change/rate~1~0");
        failure(() -> readPatch(PATCH + ",\"change\":null,\"change\":null}"), DUPLICATE, "/change");
        failure(() -> readPatch(PATCH.replace("{\"rate/~\":null}", "null") + "}"), TYPE, "/original");
    }

    private static Patch readPatch(String input) {
        return PatchReader.read(input.getBytes(UTF_8), new JsonReadLimits(2, 100, 10));
    }

    private static JsonReadException failure(Runnable read, JsonReadException.Code code, String pointer) {
        try {
            read.run();
            throw new AssertionError("Expected " + code + " at " + pointer);
        } catch (JsonReadException ex) {
            if (ex.getCode() != code || !pointer.equals(ex.getPointer())) {
                throw new AssertionError(ex.getCode() + " at " + ex.getPointer(), ex);
            }
            return ex;
        }
    }
}
