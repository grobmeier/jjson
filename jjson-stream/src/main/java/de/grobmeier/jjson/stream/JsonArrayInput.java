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
import java.nio.BufferUnderflowException;
import java.util.Arrays;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.Supplier;

/** Frame root array items. The generated cursor validates each item and owns its result. */
final class JsonArrayInput {
    // Internal signal only. A split token needs no stack trace or user-visible error.
    static final BufferUnderflowException NEED_ITEM = new BufferUnderflowException();

    private final InputStream input;
    private byte[] buffer = new byte[256];
    private final int maxItemBytes;
    private byte[] item;
    private int next;
    private int available;
    private long offset;
    private long line = 1;
    private long column = 1;
    private boolean afterCR;

    JsonArrayInput(InputStream input, int maxItemBytes) {
        this.input = Objects.requireNonNull(input, "input");
        if (maxItemBytes < 1) {
            throw new IllegalArgumentException("maxItemBytes must be positive");
        }
        this.maxItemBytes = maxItemBytes;
    }

    <T> void read(JsonCursor cursor, boolean nullable, int min, int max,
            Supplier<T> readItem, Consumer<? super T> consumer) throws IOException {
        int first = nonSpace();
        if (nullable && first == 'n') {
            for (int i = 0; i < 4; i++) {
                int ch = peek();
                if (ch != "null".charAt(i)) {
                    throw failure(Code.SYNTAX, "Invalid JSON literal", "");
                }
                advance(ch);
            }
        } else {
            if (first != '[') {
                String actual = JsonCursor.tokenType(first);
                if (actual == null) {
                    throw failure(Code.SYNTAX, "Expected [", "");
                }
                throw new JsonReadException("Expected [", Code.TYPE, offset, line, column, "", "array", actual);
            }
            advance(first);
            int count = 0;
            if (nonSpace() != ']') {
                while (true) {
                    int ch = nonSpace();
                    if (ch < 0 || ch == ']' || ch == ',') {
                        throw failure(Code.SYNTAX, "Expected an array item", "/" + count);
                    }
                    if (count >= max) {
                        throw failure(Code.MAX_ITEMS, "Maximum array length exceeded", "/" + count);
                    }
                    T value = readValue(cursor, readItem, count);
                    int delimiter = nonSpace();
                    if (delimiter != ']' && delimiter != ',') {
                        throw failure(Code.SYNTAX, "Expected comma or closing bracket", "/" + count);
                    }
                    consumer.accept(value);
                    count++;
                    if (delimiter == ']') {
                        break;
                    }
                    advance(delimiter);
                }
            }
            if (count < min) {
                throw failure(Code.MIN_ITEMS, "Minimum array length not met", "");
            }
            advance(']');
        }
        if (nonSpace() != -1) {
            throw failure(Code.SYNTAX, "Unexpected data after the JSON document", "");
        }
    }

    private <T> T readValue(JsonCursor cursor, Supplier<T> readItem, int index) throws IOException {
        // Try the existing bytes without changing the stream position. A number can end
        // at any digit, so only accept a result when its delimiter is already visible.
        int limit = next + Math.min(available - next, maxItemBytes);
        if (available - next >= 2) {
            cursor.useItem(buffer, next, limit, true);
            try {
                T value = readItem.get();
                int end = cursor.itemEnd();
                if (end < available && (buffer[end] == ',' || buffer[end] == ']' || space(buffer[end]))) {
                    advanceTo(end);
                    return value;
                }
            } catch (BufferUnderflowException incomplete) {
                if (incomplete != NEED_ITEM) {
                    throw incomplete;
                }
                // Retry from the original position, including for errors that need an item-relative pointer.
            }
        }
        return readFramed(cursor, readItem, index);
    }

    private void advanceTo(int end) {
        while (next < end) {
            if (next <= end - Long.BYTES && JsonCursor.plainAscii(buffer, next)) {
                next += Long.BYTES;
                offset += Long.BYTES;
                column += Long.BYTES;
                afterCR = false;
            } else {
                advance(buffer[next] & 0xff);
            }
        }
    }

    private <T> T readFramed(JsonCursor cursor, Supplier<T> readItem, int index) throws IOException {
        if (item == null) {
            item = new byte[Math.min(256, maxItemBytes)];
        }
        long start = offset;
        long startLine = line;
        long startColumn = column;
        int length = frame(index);
        cursor.useItem(item, 0, length, false);
        try {
            T value = readItem.get();
            cursor.finish();
            return value;
        } catch (JsonReadException failure) {
            throw failure.inArray(index, start, startLine, startColumn);
        }
    }

    // Only locate the boundary. Reuse the byte-array reader for syntax, UTF-8 and contract checks.
    private int frame(int index) throws IOException {
        int length = 0;
        int nesting = 0;
        boolean quoted = false;
        boolean escaped = false;
        for (int ch; (ch = peek()) >= 0; ) {
            if (!quoted && nesting == 0 && (ch == ',' || ch == ']' || space(ch))) {
                break;
            }
            if (length == maxItemBytes) {
                throw failure(Code.MAX_ITEM_BYTES, "Maximum encoded item length exceeded", "/" + index);
            }
            if (length == item.length) {
                item = Arrays.copyOf(item, length + Math.min(length, maxItemBytes - length));
            }
            if (quoted && !escaped) {
                // Plain ASCII contains no quote, escape or line break. Every byte advances one column.
                int limit = Math.min(available - next, item.length - length);
                int run = 0;
                while (run <= limit - Long.BYTES && JsonCursor.specialBytes(buffer, next + run) == 0) {
                    run += Long.BYTES;
                }
                if (run != 0) {
                    System.arraycopy(buffer, next, item, length, run);
                    next += run;
                    length += run;
                    offset += run;
                    column += run;
                    afterCR = false;
                    continue;
                }
            }
            item[length++] = (byte) ch;
            advance(ch);
            if (quoted) {
                if (escaped) {
                    escaped = false;
                } else if (ch == '\\') {
                    escaped = true;
                } else if (ch == '"') {
                    quoted = false;
                    if (nesting == 0) {
                        break;
                    }
                }
            } else if (ch == '"') {
                quoted = true;
            } else if (ch == '{' || ch == '[') {
                nesting++;
            } else if (ch == '}' || ch == ']') {
                if (--nesting <= 0) {
                    break;
                }
            }
        }
        return length;
    }

    private int peek() throws IOException {
        if (next == available) {
            // Only grow at a refill. A short read does not imply end of input.
            final int streamBufferSize = 8192;
            if (buffer.length < streamBufferSize && offset >= buffer.length) {
                buffer = new byte[streamBufferSize];
            }
            int read = input.read(buffer);
            if (read < 0) {
                return -1;
            }
            if (read == 0) {
                throw new IOException("InputStream returned zero bytes");
            }
            next = 0;
            available = read;
        }
        return buffer[next] & 0xff;
    }

    private static boolean space(int ch) {
        return ch == ' ' || ch == '\t' || ch == '\n' || ch == '\r';
    }

    private int nonSpace() throws IOException {
        int ch;
        while (space(ch = peek())) {
            advance(ch);
        }
        return ch;
    }

    private void advance(int ch) {
        next++;
        offset++;
        if (ch == '\n' || ch == '\r') {
            if (ch == '\r' || !afterCR) {
                line++;
            }
            column = 1;
        } else if ((ch & 0xc0) != 0x80) {
            column++;
        }
        afterCR = ch == '\r';
    }

    private JsonReadException failure(Code code, String message, String pointer) {
        return new JsonReadException(message, code, offset, line, column, pointer, null, null);
    }
}
