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
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Map;

/**
 * Encoding support for generated record writers. Each instance buffers one
 * document. The processor checks the record graph and nesting depth at compile time.
 */
public abstract class JsonResponseBuffer extends Utf8Output {
    private static final int MAX_SCRATCH = 32 * 1024;
    private static final ThreadLocal<byte[]> SCRATCH = new ThreadLocal<>();
    private boolean sent;
    private int depth;
    private DynamicWriter dynamic;

    /** Create a response with the default value limits and a separate byte limit. */
    protected JsonResponseBuffer(int maxBytes, int hint) {
        super(responseLimits(maxBytes));
        byte[] scratch = SCRATCH.get();
        if (scratch != null && scratch.length <= maxBytes) {
            SCRATCH.set(null);
            output = scratch;
        } else {
            output = new byte[Math.min(maxBytes, Math.max(64, Math.min(hint, 65536)))];
        }
    }

    /** Estimate the next initial capacity with some room for variation. */
    public final int nextCapacity() {
        int estimate = Math.min(size, 65536);
        return Math.max(64, Math.min(65536, estimate + (estimate >>> 4)));
    }

    private static DynamicJson responseLimits(int maxBytes) {
        var defaults = DynamicJson.DEFAULT;
        return maxBytes == defaults.maxBytes() ? defaults : new DynamicJson(maxBytes,
                defaults.limits(), defaults.maxProperties(), defaults.maxNumberChars());
    }

    /** Start a record. */
    protected final void beginObject() { put('{'); depth++; }

    /** Finish a record. */
    protected final void endObject() { put('}'); depth--; }

    /** Start a list. */
    protected final void beginArray() { put('['); depth++; }

    /** Finish a list. */
    protected final void endArray() { put(']'); depth--; }

    /** Append a JSON object within the current document's byte and nesting limits. */
    protected final void dynamicObject(Map<String, Object> value) {
        if (dynamic == null) dynamic = new DynamicWriter(config);
        try {
            dynamic.append(this, value, depth);
        } catch (RuntimeException failure) {
            // Discard any open traversal frames on failure.
            dynamic = null;
            throw failure;
        }
    }

    /** Emit the next property name. Count only the properties present in this record. */
    protected final void property(int index, String name) {
        if (index >= config.maxProperties()) throw new IllegalArgumentException("Too many object properties");
        if (index > 0) put(',');
        quoted(name);
        put(':');
    }

    /** Copy a constant JSON property prefix. Skip its comma for the first field. */
    protected final void property(int index, byte[] prefix) {
        if (index >= config.maxProperties()) throw new IllegalArgumentException("Too many object properties");
        int start = index == 0 ? 1 : 0;
        int length = prefix.length - start;
        reserve(length);
        System.arraycopy(prefix, start, output, size, length);
        size += length;
    }

    /** Check the array limit before encoding the next item. */
    protected final void element(int index) {
        if (index >= config.limits().maxArrayItems()) throw new IllegalArgumentException("Too many array items");
        if (index > 0) put(',');
    }

    /** Check inclusive component bounds before writing the integer. */
    protected final void integer(long value, long min, long max) {
        if (value < min || value > max) throw new IllegalArgumentException("Integer outside bounds");
        integer(value);
    }

    /** Write an integer without boxing or allocating a decimal string. */
    protected final void integer(long value) {
        signedInteger(value);
    }

    /** Encode a scalar or an explicit null. */
    protected final void scalar(Object value) {
        if (value == null) ascii("null");
        else if (value instanceof String text) quoted(text);
        else if (value instanceof Boolean flag) ascii(flag ? "true" : "false");
        else if (value instanceof Number number) numeric(number);
        else throw new IllegalArgumentException("Unsupported JSON scalar");
    }

    /** Return an independent copy of the complete document. */
    public byte[] toByteArray() {
        return Arrays.copyOf(output, size);
    }

    /** Decode only the written bytes, without making an intermediate byte array. */
    public String toUtf8String() {
        return new String(output, 0, size, StandardCharsets.UTF_8);
    }

    /** Send the encoded bytes without closing or flushing the transport. */
    public final void sendTo(OutputStream destination) throws IOException {
        // A stream can retain the array or start another write on this thread.
        // Return only an erased private buffer, never a buffer exposed to the transport.
        if (!sent && output.length >= 1024 && output.length <= MAX_SCRATCH) {
            byte[] scratch = output;
            output = Arrays.copyOf(scratch, size);
            Arrays.fill(scratch, 0, size, (byte) 0);
            SCRATCH.set(scratch);
        }
        sent = true;
        destination.write(output, 0, size);
    }
}
