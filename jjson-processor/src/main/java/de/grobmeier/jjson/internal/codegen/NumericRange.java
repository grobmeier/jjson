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

import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.Map;

/** Resolve competing bounds once when compiling the schema. */
record NumericRange(Bound lower, Bound upper) {
    record Bound(BigDecimal value, boolean exclusive) {
        boolean excludes(BigDecimal candidate, int direction) {
            int order = candidate.compareTo(value) * direction;
            return order < 0 || (order == 0 && exclusive);
        }
    }

    static NumericRange compile(Map<String, Object> schema, String location, boolean integer) {
        Bound lower = stronger(schema, location, "minimum", "exclusiveMinimum", 1);
        Bound upper = stronger(schema, location, "maximum", "exclusiveMaximum", -1);
        if (lower == null && upper == null) {
            return null;
        }
        var range = new NumericRange(lower, upper);
        if (integer ? !range.containsLong() : range.isEmpty()) {
            throw new IllegalArgumentException(location + " has no values within the numeric bounds");
        }
        return range;
    }

    private static Bound stronger(Map<String, Object> schema, String location,
            String inclusiveKey, String exclusiveKey, int direction) {
        Bound inclusive = bound(schema, location, inclusiveKey, false);
        Bound exclusive = bound(schema, location, exclusiveKey, true);
        if (inclusive == null || (exclusive != null && exclusive.excludes(inclusive.value(), direction))) {
            return exclusive;
        }
        return inclusive;
    }

    private static Bound bound(Map<String, Object> schema, String location, String key, boolean exclusive) {
        if (!schema.containsKey(key)) {
            return null;
        }
        Object value = schema.get(key);
        if (value instanceof BigInteger integer) {
            return new Bound(new BigDecimal(integer), exclusive);
        }
        if (value instanceof BigDecimal decimal) {
            return new Bound(decimal, exclusive);
        }
        throw new IllegalArgumentException(location + "." + key + " must be a number");
    }

    private boolean isEmpty() {
        return lower != null && upper != null
                && (lower.excludes(upper.value(), 1) || upper.excludes(lower.value(), -1));
    }

    private boolean containsLong() {
        long first = Long.MIN_VALUE;
        if (lower != null && lower.excludes(BigDecimal.valueOf(first), 1)) {
            if (lower.excludes(BigDecimal.valueOf(Long.MAX_VALUE), 1)) {
                return false;
            }
            // Truncate only after checking the range. Round up if the bound excludes this integer.
            first = lower.value().longValue();
            if (lower.excludes(BigDecimal.valueOf(first), 1)) {
                first++;
            }
        }
        return upper == null || !upper.excludes(BigDecimal.valueOf(first), -1);
    }
}
