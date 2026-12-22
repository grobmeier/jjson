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
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Container frames replace recursive calls. Keys are compared after escape decoding. */
final class DynamicReader extends JsonCursor {
    private final byte[] bytes;
    private final DynamicJson config;
    private String[] names;
    private Frame[] stack = new Frame[4];
    private int depth;

    DynamicReader(byte[] bytes, DynamicJson config) {
        super(bytes, config.limits());
        this.bytes = bytes;
        this.config = config;
    }

    private static final class Frame {
        Map<String, Object> object;
        List<Object> array;

        void open(boolean isObject) {
            object = isObject ? new LinkedHashMap<>(4) : null;
            array = isObject ? null : new ArrayList<>();
        }

        int close() {
            return object != null ? '}' : ']';
        }
    }

    private int token() {
        int at = valueOffset();
        return at == bytes.length ? -1 : bytes[at] & 255;
    }

    Object root(int required, boolean stringsOnly) {
        if (token() != required) {
            expect(required);
        }
        return document(stringsOnly);
    }

    Object document(boolean stringsOnly) {
        Object root = value();
        while (depth > 0) {
            Frame frame = stack[depth - 1];
            int size = frame.object != null ? frame.object.size() : frame.array.size();
            if (take(frame.close())) {
                depth--;
                continue;
            }
            if (size != 0) {
                expect(',');
            }
            if (frame.object != null) {
                int at = valueOffset();
                if (token() != '"') {
                    throw error("Expected an object key");
                }
                String key = name(at);
                if (frame.object.containsKey(key)) {
                    throw JsonLocation.failure("Duplicate object key", Code.DUPLICATE, bytes, at, key, null, null);
                }
                if (size >= config.maxProperties()) {
                    throw JsonLocation.failure("Too many object properties", Code.MAX_PROPERTIES, bytes, at, key, null, null);
                }
                Object item = stringsOnly ? (takeNull() ? null : string()) : value();
                frame.object.put(key, item);
            } else {
                if (size >= config.limits().maxArrayItems()) {
                    throw tooManyItems();
                }
                frame.array.add(value());
            }
        }
        finish();
        return root;
    }

    private Object value() {
        int first = token();
        return switch (first) {
            case '{', '[' -> {
                checkDepth(depth);
                expect(first);
                if (depth == stack.length) stack = Arrays.copyOf(stack, depth * 2);
                Frame frame = stack[depth];
                if (frame == null) stack[depth] = frame = new Frame();
                frame.open(first == '{');
                depth++;
                yield first == '{' ? frame.object : frame.array;
            }
            case '"' -> string();
            case 't', 'f' -> readBoolean();
            case 'n' -> {
                takeNull();
                yield null;
            }
            default -> {
                if (first != '-' && (first < '0' || first > '9')) {
                    throw error("Expected a JSON value");
                }
                yield dynamicNumber(config.maxNumberChars());
            }
        };
    }

    private String name(int at) {
        // Only reuse a name after matching every plain ASCII byte and its closing quote.
        int slot = 0;
        if (at < bytes.length - 2 && bytes.length >= 128) {
            if (names == null) names = new String[32];
            slot = (31 * bytes[at + 1] + bytes[at + 2]) & 31;
            String previous = names[slot];
            if (previous != null && sameName(at + 1, previous)) {
                acceptName(previous.length(), 0);
                return previous;
            }
        }
        boolean escaped = scanString();
        String key = decodeString(escaped);
        if (escaped || !isAsciiString()) {
            checked(key, at);
        } else if (names != null && key.length() <= 64) {
            names[slot] = key;
        }
        expect(':');
        return key;
    }

    private boolean sameName(int first, String key) {
        int n = key.length();
        if (n >= bytes.length - first || bytes[first + n] != '"') return false;
        for (int i = 0; i < n; i++) {
            if (bytes[first + i] != key.charAt(i)) return false;
        }
        return true;
    }

    private String string() {
        int at = valueOffset();
        return checked(readString(), at);
    }

    private String checked(String text, int at) {
        // Escaped UTF-16 code units must form scalar values just like raw UTF-8.
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (Character.isSurrogate(c)) {
                if (i + 1 >= text.length() || !Character.isSurrogatePair(c, text.charAt(i + 1))) {
                    throw JsonLocation.failure("Unpaired surrogate", Code.SYNTAX, bytes, at, null, null, null);
                }
                i++;
            }
        }
        return text;
    }
}
