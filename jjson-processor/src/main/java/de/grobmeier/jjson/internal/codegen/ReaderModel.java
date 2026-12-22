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
package de.grobmeier.jjson.internal.codegen;

import java.util.List;
import java.util.Map;

/** The shared input for Java source generation. */
final class ReaderModel {
    private ReaderModel() {}

    // Use the qualified name to avoid collisions and keep Stream off the processor path.
    static final String FIELD_TYPE = "de.grobmeier.jjson.stream.JsonField";

    enum Kind { OBJECT, ARRAY, MAP, STRING, BOOLEAN, INT32, INTEGER, NUMBER }

    record Size(int min, int max) {}

    record Value(Kind kind, String javaType, boolean nullable, Size size, NumericRange range,
            Value item, ScalarChoices choices) {
        Value asNullable() {
            return new Value(kind, javaType, true, size, range, item, choices);
        }

        static Value scalar(Map<String, Object> schema, String location, Kind kind,
                String javaType, boolean nullable, Size size, NumericRange range) {
            var choices = ScalarChoices.compile(schema, location, kind, nullable, size, range);
            return new Value(kind, javaType, nullable, size, range, null, choices);
        }
    }

    record IntegerToken(long min, long max) {
        String arguments() {
            return min + "L, " + max + "L";
        }
    }

    record Property(int index, String javaName, Value value, boolean trackPresence, IntegerToken token) {
        Property(int index, String javaName, Value value, boolean trackPresence) {
            this(index, javaName, value, trackPresence, null);
        }
    }

    record Shape(String name, String methodSuffix, Map<String, Property> properties,
            List<String> required, boolean allowExtra) {
        Shape(String name, Map<String, Property> properties, List<String> required, boolean allowExtra) {
            this(name, name, properties, required, allowExtra);
        }
    }
    record Contract(String packageName, String readerName, Value root, Map<String, Shape> objects) {}
}
