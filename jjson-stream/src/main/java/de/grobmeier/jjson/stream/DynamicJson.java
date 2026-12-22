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
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Bounded UTF-8 JSON trees. Each call creates an independent mutable tree or byte array.
 * This codec is immutable. Callers must not change inputs during a call.
 *
 * @param maxBytes maximum encoded document length in either direction
 * @param limits maximum container depth, string length in code points and array size
 * @param maxProperties maximum entries in any one object
 * @param maxNumberChars maximum characters in any one JSON number
 */
public record DynamicJson(int maxBytes, JsonReadLimits limits, int maxProperties, int maxNumberChars) {
    /** One MiB, 128 containers, 262144 code points per string, 65536 entries and 1024 numeric characters. */
    public static final DynamicJson DEFAULT = new DynamicJson(
            1 << 20, new JsonReadLimits(128, 262144, 65536), 65536, 1024);

    public DynamicJson {
        Objects.requireNonNull(limits, "limits");
        if (maxBytes < 1 || maxBytes == Integer.MAX_VALUE || maxProperties < 0 || maxNumberChars < 1) {
            throw new IllegalArgumentException("Invalid document, property or numeric limit");
        }
    }

    /** Read a single value, including a scalar or JSON null. */
    public Object read(byte[] utf8) {
        return reader(utf8).document(false);
    }

    /** Read one complete document through EOF, consuming at most maxBytes + 1 bytes. Leave the stream open. */
    public Object read(InputStream input) throws IOException {
        return read(input.readNBytes(maxBytes + 1));
    }

    /** Require an object. Preserve member order and explicit nulls. */
    @SuppressWarnings("unchecked")
    public Map<String, Object> readObject(byte[] utf8) {
        return (Map<String, Object>) reader(utf8).root('{', false);
    }

    /** Require a root array. */
    @SuppressWarnings("unchecked")
    public List<Object> readArray(byte[] utf8) {
        return (List<Object>) reader(utf8).root('[', false);
    }

    /** Require an object whose values are strings or null. No value coercion. */
    @SuppressWarnings("unchecked")
    public Map<String, String> readStringMap(byte[] utf8) {
        return (Map<String, String>) reader(utf8).root('{', true);
    }

    private DynamicReader reader(byte[] utf8) {
        if (utf8.length > maxBytes) {
            throw new JsonReadException("Maximum document length exceeded", Code.MAX_DOCUMENT_BYTES,
                    0, 1, 1, "", null, null);
        }
        return new DynamicReader(utf8, this);
    }

    /** Indent dynamic output with two spaces per level. Keep this codec compact. */
    public JsonOutputs pretty() {
        return new JsonOutputs(this, Map.of(), true);
    }

    /** Encode one JSON value. Reject unsupported types, invalid Unicode, cycles and non-finite numbers. */
    public byte[] write(Object value) {
        return new DynamicWriter(this).encode(value);
    }

    /** Return the JSON text without a trailing newline. */
    public String writeString(Object value) {
        return new String(write(value), StandardCharsets.UTF_8);
    }

    /** Validate and buffer the whole document before writing. Leave the destination open. */
    public void writeTo(Object value, OutputStream output) throws IOException {
        new DynamicWriter(this).writeTo(value, output);
    }
}
