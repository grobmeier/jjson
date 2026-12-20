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

import de.grobmeier.jjson.stream.JsonReadException.Code;

/**
 * Locate an error in the validated prefix. Keep only the offsets of active
 * keys and array indices. Decode those keys after the scan, on failure only.
 */
final class JsonLocation extends JsonCursor {
    private final int[] keys = new int[JsonCursor.MAX_DEPTH];
    private final int[] indices = new int[JsonCursor.MAX_DEPTH];
    private int depth;
    private int line = 1;
    private int column = 1;

    static JsonReadException failure(String message, Code code, byte[] source, int offset,
            String member, String expected, String actual) {
        var location = new JsonLocation(source, offset);
        String pointer = location.pointer(code == Code.REQUIRED || code == Code.MIN_ITEMS, member);
        return new JsonReadException(message, code, offset, location.line, location.column, pointer, expected, actual);
    }

    private JsonLocation(byte[] source, int end) {
        super(source);
        boolean quoted = false;
        boolean escaped = false;
        int quote = -1;
        for (int i = 0; i < end; i++) {
            int ch = source[i] & 0xff;
            if (ch == '\r' || ch == '\n') {
                if (ch == '\r' || i == 0 || source[i - 1] != '\r') {
                    line++;
                }
                column = 1;
            } else if ((ch & 0xc0) != 0x80) {
                column++;
            }
            if (quoted) {
                if (escaped) {
                    escaped = false;
                } else if (ch == '\\') {
                    escaped = true;
                } else if (ch == '"') {
                    quoted = false;
                }
            } else if (ch == '"') {
                quote = i;
                quoted = true;
            } else if ((ch == '{' || ch == '[') && depth < keys.length) {
                keys[depth] = -1;
                indices[depth++] = ch == '[' ? 0 : -1;
            } else if (depth > 0) {
                switch (ch) {
                    case '}', ']' -> depth--;
                    case ':' -> keys[depth - 1] = quote;
                    case ',' -> {
                        keys[depth - 1] = -1;
                        if (indices[depth - 1] >= 0) {
                            indices[depth - 1]++;
                        }
                    }
                }
            }
        }
    }

    private String pointer(boolean container, String member) {
        var path = new StringBuilder();
        for (int i = 0; i < depth - (container ? 1 : 0); i++) {
            if (indices[i] >= 0) {
                path.append('/').append(indices[i]);
            } else if (keys[i] >= 0) {
                append(path, keyAt(keys[i]));
            }
        }
        if (member != null) {
            append(path, member);
        }
        return path.toString();
    }

    private static void append(StringBuilder path, String key) {
        path.append('/').append(key.replace("~", "~0").replace("/", "~1"));
    }
}
