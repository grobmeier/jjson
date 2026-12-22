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
    private int depth;

    /** Create a response with the default value limits and a separate byte limit. */
    protected JsonResponseBuffer(int maxBytes, int hint) {
        super(responseLimits(maxBytes));
        // Streams can retain the array. Share only a bounded size estimate.
        output = new byte[Math.min(maxBytes, Math.max(64, Math.min(hint, 65536)))];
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
        DynamicWriter.append(this, value, depth);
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
        // Keep the magnitude negative so the minimum long is representable.
        long digits = value > 0 ? -value : value;
        int length = value < 0 ? 2 : 1;
        for (long n = digits; n <= -10; n /= 10) length++;
        if (length > config.maxNumberChars()) throw new IllegalArgumentException("Number too long");
        reserve(length);
        int end = size + length;
        int index = end;
        do {
            output[--index] = (byte) ('0' - digits % 10);
            digits /= 10;
        } while (digits != 0);
        if (value < 0) output[size] = '-';
        size = end;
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
        destination.write(output, 0, size);
    }
}
