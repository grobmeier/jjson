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
import java.io.UncheckedIOException;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BiConsumer;

final class DynamicWriter extends Utf8Output implements BiConsumer<Object, Object> {
    private final Map<Class<?>, List<JsonOutputs.Field>> registry;
    private static final int MAX_RETAINED = 8192;
    private static final ThreadLocal<byte[]> SCRATCH = new ThreadLocal<>();
    private static final int CHUNK_SIZE = 8192;
    private OutputStream destination;
    private final boolean indented;
    private String[] recentKeys;
    private int[] keyOffsets;
    private Frame[] stack = new Frame[4];
    private int ancestors;
    private int depth;

    // Reuse a frame for sibling nodes, including objects in long lists.
    private static final class Frame {
        Object owner;
        Iterator<?> entries;
        Set<String> keys;
        int count;
        List<JsonOutputs.Field> fields;
        boolean object;

        void open(Object value, List<JsonOutputs.Field> fields) {
            owner = value;
            count = 0;
            keys = null;
            this.fields = fields;
            object = fields != null || value instanceof Map<?, ?>;
            if (fields != null) return;
            if (value instanceof Map<?, ?> map) {
                entries = map.entrySet().iterator();
                // Only these exact implementations guarantee distinct keys by String.equals.
                // Keep independent checks for identity maps, subclasses and custom comparators.
                if (map.getClass() != LinkedHashMap.class && map.getClass() != HashMap.class) {
                    keys = new HashSet<>();
                }
            } else {
                entries = value instanceof List<?> list ? list.iterator() : (Iterator<?>) value;
            }
        }
    }

    DynamicWriter(DynamicJson config) {
        this(config, Map.of(), false);
    }

    DynamicWriter(DynamicJson config, Map<Class<?>, List<JsonOutputs.Field>> registry, boolean indented) {
        super(config);
        this.indented = indented;
        this.registry = registry;
    }

    // One writer per response. Earlier key offsets stay valid when the parent grows its array.
    void append(Utf8Output parent, Map<String, Object> value, int ancestors) {
        this.ancestors = ancestors;
        output = parent.output;
        size = parent.size;
        // The parser returns LinkedHashMap. Only the exact class has trusted key and traversal semantics.
        if (value.getClass() == LinkedHashMap.class) {
            if (ancestors >= config.limits().maxDepth()) {
                throw new IllegalArgumentException("Maximum nesting depth exceeded");
            }
            if (stack[0] == null) stack[0] = new Frame();
            Frame root = stack[0];
            root.owner = value;
            root.count = 0;
            depth = 1;
            put('{');
            value.forEach(this);
            put('}');
            depth = 0;
            root.owner = null;
        } else {
            render(value);
        }
        parent.output = output;
        parent.size = size;
        output = null;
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

    void streamTo(Object root, OutputStream destination) throws IOException {
        this.destination = destination;
        output = new byte[Math.min(CHUNK_SIZE, byteLimit)];
        try {
            render(root);
        } catch (WriteFailure failure) {
            throw failure.getCause();
        }
        if (size > 0) destination.write(output, 0, size);
    }

    // Distinguish transport errors from an UncheckedIOException thrown by an accessor.
    private static final class WriteFailure extends UncheckedIOException {
        @java.io.Serial private static final long serialVersionUID = 8534579741226136118L;

        WriteFailure(IOException cause) { super(cause); }
    }

    @Override
    int reserveRun(int length) {
        if (destination == null) return super.reserveRun(length);
        reserve(1);
        return Math.min(length, Math.min(output.length, byteLimit) - size);
    }

    @Override
    void grow(int required) {
        if (destination == null) {
            super.grow(required);
            return;
        }
        // reserve() already checked the complete byte budget. Fixed-width writes
        // fit in an empty chunk. Only this call ever uses the destination buffer.
        try {
            destination.write(output, 0, size);
        } catch (IOException failure) {
            throw new WriteFailure(failure);
        }
        byteLimit -= size;
        size = 0;
    }

    @Override
    public void accept(Object key, Object entry) {
        if (!(key instanceof String name)) throw new IllegalArgumentException("Expected a string key");
        if (stack[0].count >= config.maxProperties()) throw new IllegalArgumentException("Too many object properties");
        if (stack[0].count++ > 0) put(',');
        quoted(name);
        put(':');
        render(entry);
    }

    private void render(Object root) {
        int base = depth;
        value(root);
        while (depth != base) {
            Frame frame = stack[depth - 1];
            boolean object = frame.object;
            if (frame.fields != null ? frame.count == frame.fields.size() : !frame.entries.hasNext()) {
                if (indented && frame.count != 0) line(depth - 1);
                put(object ? '}' : ']');
                depth--;
                frame.owner = null;
                frame.entries = null;
                frame.fields = null;
                frame.keys = null;
                continue;
            }
            int limit = object ? config.maxProperties() : config.limits().maxArrayItems();
            if (frame.count >= limit) {
                throw new IllegalArgumentException(object ? "Too many object properties" : "Too many array items");
            }
            if (frame.count++ > 0) put(',');
            if (indented) line(depth);
            if (frame.fields != null) {
                var field = frame.fields.get(frame.count - 1);
                quoted(field.key());
                put(':');
                if (indented) put(' ');
                value(field.getter().apply(frame.owner));
            } else if (object) {
                if (!(frame.entries.next() instanceof Map.Entry<?, ?> entry) || !(entry.getKey() instanceof String key)) {
                    throw new IllegalArgumentException("Expected a string key");
                }
                if (frame.keys != null && !frame.keys.add(key)) throw new IllegalArgumentException("Duplicate object key");
                writeKey(key, frame.count);
                put(':');
                if (indented) put(' ');
                value(entry.getValue());
            } else {
                value(frame.entries.next());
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
            if (fields == null && !(item instanceof Map<?, ?> || item instanceof List<?>)
                    && !(destination != null && item instanceof Iterator<?>)) {
                throw new IllegalArgumentException("Unsupported JSON value type");
            }
            if (ancestors + depth >= config.limits().maxDepth()) {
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

    private void writeKey(String key, int index) {
        // Cached offsets refer to one contiguous document and cannot survive a chunk boundary.
        if (destination != null || index > 8 || key.length() > 64 || depth == 1) {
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

    private void line(int level) {
        int spaces = 2 * level;
        reserve(1 + spaces);
        output[size++] = '\n';
        Arrays.fill(output, size, size + spaces, (byte) ' ');
        size += spaces;
    }
}
