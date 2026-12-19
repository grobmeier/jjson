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

/**
 * Resource limits for one generated reader call. A limit applies independently
 * to each container or string, including skipped values.
 *
 * @param maxDepth maximum number of open containers, from 1 to 128
 * @param maxStringLength maximum decoded code points in a string or property name
 * @param maxArrayItems maximum number of entries in one array, including nulls
 */
public record JsonReadLimits(int maxDepth, int maxStringLength, int maxArrayItems) {
    /** Use the standard depth limit and apply only schema bounds to strings and arrays. */
    public static final JsonReadLimits DEFAULT =
            new JsonReadLimits(JsonCursor.MAX_DEPTH, Integer.MAX_VALUE, Integer.MAX_VALUE);

    public JsonReadLimits {
        if (maxDepth < 1 || maxDepth > JsonCursor.MAX_DEPTH) {
            throw new IllegalArgumentException("maxDepth must be between 1 and " + JsonCursor.MAX_DEPTH);
        }
        if (maxStringLength < 0) {
            throw new IllegalArgumentException("maxStringLength must be non-negative");
        }
        if (maxArrayItems < 0) {
            throw new IllegalArgumentException("maxArrayItems must be non-negative");
        }
    }
}
