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

import java.io.IOException;
import java.io.OutputStream;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;

final class DynamicWriter {
    private static final String HEX = "0123456789abcdef";
    private final DynamicJson config;
    private final Map<Class<?>, List<JsonOutputs.Field>> registry;
    private static final int MAX_RETAINED = 8192;
    private static final ThreadLocal<byte[]> SCRATCH = new ThreadLocal<>();
    private byte[] output;
    private final boolean indented;
    private String[] recentKeys;
    private int[] keyOffsets;
    private int size;
    private Frame[] stack = new Frame[4];
    private int depth;

    // Reuse a frame for sibling nodes, including objects in long lists.
    private static final class Frame {
        Object owner;
        Iterator<?> entries;
        Set<String> keys;
        int count;
        boolean model;
        boolean object;

        void open(Object value, List<JsonOutputs.Field> fields) {
            owner = value;
            count = 0;
            keys = null;
            model = fields != null;
            object = model || value instanceof Map<?, ?>;
            if (model) {
                entries = fields.iterator();
            } else if (value instanceof Map<?, ?> map) {
                entries = map.entrySet().iterator();
                // Only these exact implementations guarantee distinct keys by String.equals.
                // Keep independent checks for identity maps, subclasses and custom comparators.
                if (map.getClass() != LinkedHashMap.class && map.getClass() != HashMap.class) {
                    keys = new HashSet<>();
                }
            } else {
                entries = ((List<?>) value).iterator();
            }
        }
    }

    DynamicWriter(DynamicJson config) {
        this(config, Map.of(), false);
    }

    DynamicWriter(DynamicJson config, Map<Class<?>, List<JsonOutputs.Field>> registry, boolean indented) {
        this.indented = indented;
        this.config = config;
        this.registry = registry;
    }

    byte[] encode(Object root) {
        byte[] reusable = SCRATCH.get();
        if (reusable != null) SCRATCH.set(null); // Allow a getter to call the codec again.
        output = reusable != null ? reusable : new byte[Math.min(128, config.maxBytes())];
        try {
            render(root);
            return Arrays.copyOf(output, size);
        } finally {
            if (output.length <= MAX_RETAINED) {
                Arrays.fill(output, 0, size, (byte) 0);
                SCRATCH.set(output);
            }
        }
    }

    void writeTo(Object root, OutputStream destination) throws IOException {
        // A caller-supplied stream can retain the array. Never lend it the cached buffer.
        output = new byte[Math.min(256, config.maxBytes())];
        render(root);
        destination.write(output, 0, size);
    }

    private void render(Object root) {
        value(root);
        while (depth != 0) {
            Frame frame = stack[depth - 1];
            boolean object = frame.object;
            if (!frame.entries.hasNext()) {
                if (indented && frame.count != 0) line(depth - 1);
                put(object ? '}' : ']');
                depth--;
                frame.owner = null;
                frame.entries = null;
                frame.keys = null;
                continue;
            }
            int limit = object ? config.maxProperties() : config.limits().maxArrayItems();
            if (frame.count >= limit) {
                throw new IllegalArgumentException(object ? "Too many object properties" : "Too many array items");
            }
            if (frame.count++ > 0) put(',');
            if (indented) line(depth);
            Object next = frame.entries.next();
            if (frame.model) {
                var field = (JsonOutputs.Field) next;
                quoted(field.key());
                put(':');
                if (indented) put(' ');
                value(field.getter().apply(frame.owner));
            } else if (object) {
                if (!(next instanceof Map.Entry<?, ?> entry) || !(entry.getKey() instanceof String key)) {
                    throw new IllegalArgumentException("Expected a string key");
                }
                if (frame.keys != null && !frame.keys.add(key)) throw new IllegalArgumentException("Duplicate object key");
                writeKey(key, frame.count);
                put(':');
                if (indented) put(' ');
                value(entry.getValue());
            } else {
                value(next);
            }
        }
    }

    private void value(Object item) {
        if (item == null) {
            ascii("null");
        } else if (item instanceof String text) {
            quoted(text);
        } else if (item instanceof Boolean flag) {
            ascii(flag ? "true" : "false");
        } else if (item instanceof Number number) {
            numeric(number);
        } else {
            var fields = registry.get(item.getClass());
            if (fields == null && !(item instanceof Map<?, ?> || item instanceof List<?>)) {
                throw new IllegalArgumentException("Unsupported JSON value type");
            }
            if (depth >= config.limits().maxDepth()) {
                throw new IllegalArgumentException("Maximum nesting depth exceeded");
            }
            for (int i = 0; i < depth; i++) {
                if (stack[i].owner == item) throw new IllegalArgumentException("Circular JSON container");
            }
            if (depth == stack.length) stack = Arrays.copyOf(stack, depth * 2);
            Frame frame = stack[depth];
            if (frame == null) stack[depth] = frame = new Frame();
            frame.open(item, fields);
            depth++;
            put(frame.object ? '{' : '[');
        }
    }

    private void numeric(Number number) {
        Class<?> type = number.getClass();
        int max = Math.min(config.maxNumberChars(), config.maxBytes() - size);
        String token;
        if (type == BigDecimal.class) {
            BigDecimal decimal = (BigDecimal) number;
            if (decimal.precision() > max) throw new IllegalArgumentException("Number too long");
            // BigDecimal permits some scales that its string constructor cannot read back.
            long exponent = (long) decimal.precision() - decimal.scale() - 1;
            if (exponent > Integer.MAX_VALUE) throw new IllegalArgumentException("Decimal outside supported range");
            token = decimal.toString();
            if (decimal.scale() == 0) token += "E+0";
        } else if (type == BigInteger.class) {
            checkMagnitude((BigInteger) number, max);
            token = number.toString();
        } else if (number instanceof Integer || number instanceof Long || number instanceof Byte
                || number instanceof Short || number instanceof Double d && Double.isFinite(d)
                || number instanceof Float f && Float.isFinite(f)) {
            token = number.toString();
        } else {
            throw new IllegalArgumentException("Expected a supported finite number");
        }
        if (token.length() > config.maxNumberChars()) throw new IllegalArgumentException("Number too long");
        ascii(token);
    }

    private static void checkMagnitude(BigInteger number, int max) {
        // Bound conversion work before materializing a decimal string.
        if (number.bitLength() > 4L * max) throw new IllegalArgumentException("Number too long");
    }

    private void writeKey(String key, int index) {
        if (index > 8 || key.length() > 64 || depth == 1) {
            quoted(key);
            return;
        }
        if (recentKeys == null) {
            recentKeys = new String[8];
            keyOffsets = new int[16];
        }
        int slot = index - 1;
        if (recentKeys[slot] == key) {
            int n = keyOffsets[slot + 8];
            reserve(n);
            System.arraycopy(output, keyOffsets[slot], output, size, n);
            size += n;
        } else {
            int start = size;
            quoted(key);
            recentKeys[slot] = key;
            keyOffsets[slot] = start;
            keyOffsets[slot + 8] = size - start;
        }
    }

    private void quoted(String text) {
        int n = text.length();
        int i = 0;
        put('"');
        // Reserve once for ordinary ASCII, then use the full encoder from the first special character.
        if (n <= config.limits().maxStringLength() && n < config.maxBytes() - size) {
            reserve(n + 1);
            while (i < n) {
                char c = text.charAt(i);
                if (c < 32 || c >= 128 || c == '"' || c == '\\' || c == '<' || c == '>' || c == '&') break;
                output[size++] = (byte) c;
                i++;
            }
            if (i == n) {
                output[size++] = '"';
                return;
            }
        }
        quotedTail(text, i);
    }

    private void quotedTail(String text, int i) {
        int length = i;
        while (i < text.length()) {
            if (++length > config.limits().maxStringLength()) {
                throw new IllegalArgumentException("String too long");
            }
            int cp = text.codePointAt(i);
            i += Character.charCount(cp);
            switch (cp) {
                case '"', '\\' -> { put('\\'); put(cp); }
                case '\n' -> ascii("\\n");
                case '\r' -> ascii("\\r");
                case '\t' -> ascii("\\t");
                case '\b' -> ascii("\\b");
                case '\f' -> ascii("\\f");
                default -> {
                    if (cp >= 0xd800 && cp <= 0xdfff) {
                        throw new IllegalArgumentException("Unpaired surrogate");
                    }
                    if (cp < 32 || cp == '<' || cp == '>' || cp == '&' || cp == 0x2028 || cp == 0x2029) {
                        ascii("\\u");
                        for (int shift = 12; shift >= 0; shift -= 4) put(HEX.charAt(cp >>> shift & 15));
                    } else if (cp < 0x80) {
                        put(cp);
                    } else {
                        if (cp < 0x800) {
                            put(0xc0 | cp >>> 6);
                        } else {
                            if (cp < 0x10000) {
                                put(0xe0 | cp >>> 12);
                            } else {
                                put(0xf0 | cp >>> 18);
                                put(0x80 | cp >>> 12 & 63);
                            }
                            put(0x80 | cp >>> 6 & 63);
                        }
                        put(0x80 | cp & 63);
                    }
                }
            }
        }
        put('"');
    }

    private void line(int level) {
        int spaces = 2 * level;
        reserve(1 + spaces);
        output[size++] = '\n';
        Arrays.fill(output, size, size + spaces, (byte) ' ');
        size += spaces;
    }

    private void ascii(String value) {
        int length = value.length();
        reserve(length);
        for (int i = 0; i < length; i++) output[size++] = (byte) value.charAt(i);
    }

    private void put(int b) {
        if (size >= config.maxBytes()) throw new IllegalArgumentException("Maximum document length exceeded");
        if (size == output.length) reserve(1);
        output[size++] = (byte) b;
    }

    private void reserve(int n) {
        if (n > config.maxBytes() - size) throw new IllegalArgumentException("Maximum document length exceeded");
        int required = size + n;
        if (required > output.length) {
            long capacity = Math.max(required, 2L * output.length);
            output = Arrays.copyOf(output, (int) Math.min(capacity, config.maxBytes()));
        }
    }
}
