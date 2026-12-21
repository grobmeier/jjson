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

import de.grobmeier.jjson.internal.codegen.ReaderModel.Kind;
import de.grobmeier.jjson.internal.codegen.ReaderModel.Size;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/** A non-empty set of allowed scalar values. Track null separately from a missing keyword. */
record ScalarChoices(boolean constant, boolean allowsNull, List<Object> values) {
    static ScalarChoices compile(Map<String, Object> schema, String location, Kind kind,
            boolean nullable, Size size, NumericRange range) {
        boolean constant = schema.containsKey("const");
        boolean enumeration = schema.containsKey("enum");
        if (!constant && !enumeration) {
            return null;
        }
        // BigDecimal.compareTo treats 1.0 and 1.00 as equal. BigDecimal.equals compares scales.
        Set<Object> choices = kind == Kind.NUMBER
                ? new TreeSet<>(Comparator.nullsFirst((a, b) -> ((BigDecimal) a).compareTo((BigDecimal) b)))
                : new LinkedHashSet<>();
        if (enumeration) {
            if (!(schema.get("enum") instanceof List<?> list) || list.isEmpty()) {
                throw new IllegalArgumentException(location + ".enum must be a non-empty array");
            }
            for (int i = 0; i < list.size(); i++) {
                String path = location + ".enum[" + i + "]";
                if (!choices.add(convert(list.get(i), path, kind, nullable))) {
                    throw new IllegalArgumentException(path + " duplicates an earlier value");
                }
            }
        }
        if (constant) {
            Object value = convert(schema.get("const"), location + ".const", kind, nullable);
            if (enumeration && !choices.contains(value)) {
                throw new IllegalArgumentException(location + ".const must match an enum value");
            }
            // Once the intersection is known, one equality check enforces both keywords.
            choices.clear();
            choices.add(value);
        }
        choices.removeIf(value -> !withinBounds(value, size, range));
        if (choices.isEmpty()) {
            throw new IllegalArgumentException(location + (constant ? ".const" : ".enum")
                    + " has no values within the declared bounds");
        }
        boolean allowsNull = choices.remove(null);
        return new ScalarChoices(constant, allowsNull, List.copyOf(choices));
    }

    private static Object convert(Object value, String path, Kind kind, boolean nullable) {
        if (value == null && nullable) {
            return null;
        }
        if ((kind == Kind.STRING && value instanceof String) || (kind == Kind.BOOLEAN && value instanceof Boolean)) {
            return value;
        }
        if ((kind == Kind.INTEGER || kind == Kind.NUMBER) && value instanceof Number number) {
            BigDecimal decimal = number instanceof BigInteger integer ? new BigDecimal(integer) : (BigDecimal) number;
            if (kind == Kind.NUMBER) {
                return decimal;
            }
            try {
                return decimal.longValueExact();
            } catch (ArithmeticException failure) {
                throw new IllegalArgumentException(path + " must be a signed 64-bit integer", failure);
            }
        }
        throw new IllegalArgumentException(path + " does not match the declared scalar type");
    }

    private static boolean withinBounds(Object value, Size size, NumericRange range) {
        if (value instanceof String text && size != null) {
            int length = text.codePointCount(0, text.length());
            return length >= size.min() && length <= size.max();
        }
        if (value instanceof Number number && range != null) {
            BigDecimal decimal = number instanceof BigDecimal d ? d : BigDecimal.valueOf(number.longValue());
            return (range.lower() == null || !range.lower().excludes(decimal, 1))
                    && (range.upper() == null || !range.upper().excludes(decimal, -1));
        }
        return true;
    }
}
