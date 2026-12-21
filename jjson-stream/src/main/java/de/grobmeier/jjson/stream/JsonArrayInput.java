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

    static final BufferUnderflowException NEED_BYTES = new BufferUnderflowException();

    private static final int BUFFER_SIZE = 8192;
    private InputStream input;
    private byte[] buffer = new byte[256];
    private final int maxItemBytes;
    private byte[] item;
    private boolean eof;
    private int largestInBuffer;
    private int next;
    private int available;
    private long offset;
    private long line = 1;
    private long column = 1;
    private boolean afterCR;

    JsonArrayInput(int maxItemBytes) {
        if (maxItemBytes < 1) {
            throw new IllegalArgumentException("maxItemBytes must be positive");
        }
        this.maxItemBytes = maxItemBytes;
    }

    void reset() {
        input = null;
        largestInBuffer = 0;
        next = available = 0;
        offset = 0;
        line = column = 1;
        afterCR = eof = false;
        if (item != null && item.length > BUFFER_SIZE) {
            item = null;
        }
    }

    <T> void read(InputStream input, JsonCursor cursor, boolean nullable, int min, int max,
            Supplier<T> readItem, Consumer<? super T> consumer) throws IOException {
        this.input = Objects.requireNonNull(input, "input");
        Objects.requireNonNull(consumer, "consumer");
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
        // A short item can follow a wide one. Use the largest item in this
        // buffer as a hint, then confirm the split before reading more bytes.
        int left = available - next;
        if (left < largestInBuffer && next > 0 && available == BUFFER_SIZE && splitContainer()) {
            refill(left);
        }
        // Try the existing bytes without changing the stream position. A number can end
        // at any digit, so only accept a result when its delimiter is already visible.
        while (available - next >= 2) {
            int limit = next + Math.min(available - next, maxItemBytes);
            cursor.useItem(buffer, next, limit, true);
            try {
                T value = readItem.get();
                int end = cursor.itemEnd();
                if (end < available && (buffer[end] == ',' || buffer[end] == ']' || space(buffer[end]))) {
                    largestInBuffer = Math.max(end - next, largestInBuffer);
                    advanceTo(end);
                    return value;
                }
            } catch (BufferUnderflowException incomplete) {
                if (incomplete == NEED_BYTES) {
                    // Preserve a split item's prefix and retry once. After compaction
                    // next is zero, so a second split always uses the bounded framer.
                    if (next > 0 && available == buffer.length && available - next < maxItemBytes
                            && refill(available - next)) {
                        continue;
                    }
                } else if (incomplete != NEED_ITEM) {
                    throw incomplete;
                }
            }
            break;
        }
        return readFramed(cursor, readItem, index);
    }

    // Stop at any outer closing bracket, even a mismatched one. Leave syntax
    // and diagnostics to the reader before asking the stream for more data.
    private boolean splitContainer() {
        if (buffer[next] != '{' && buffer[next] != '[') {
            return false;
        }
        int depth = 1;
        for (int p = next + 1; p < available; p++) {
            int ch = buffer[p];
            if (ch == '"') {
                while (++p < available) {
                    p = JsonCursor.skipPlainBlocks(buffer, p, available);
                    if (p == available || buffer[p] == '"') {
                        break;
                    }
                    if (buffer[p] == '\\') {
                        p++;
                    }
                }
            } else if (ch == '[' || ch == '{') {
                depth++;
            } else if ((ch == ']' || ch == '}') && --depth == 0) {
                return false;
            }
        }
        return true;
    }

    private void advanceTo(int end) {
        while (next < end) {
            int p = next;
            int width = 0;
            while (p <= end - Long.BYTES) {
                int columns = JsonCursor.columns(buffer, p);
                if (columns < 0) {
                    break;
                }
                width += columns;
                p += Long.BYTES;
            }
            if (p != next) {
                offset += p - next;
                column += width;
                next = p;
                afterCR = false;
            }
            if (next < end) {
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
        if (next == available && (eof || !refill(0))) {
            return -1;
        }
        return buffer[next] & 0xff;
    }

    private boolean refill(int keep) throws IOException {
        byte[] previous = buffer;
        if (buffer.length < BUFFER_SIZE && (keep != 0 || offset >= buffer.length)) {
            buffer = new byte[BUFFER_SIZE];
        }
        if (keep != 0) {
            System.arraycopy(previous, next, buffer, 0, keep);
        }
        next = 0;
        largestInBuffer = 0;
        available = keep;
        int read = input.read(buffer, keep, buffer.length - keep);
        if (read < 0) {
            eof = true;
            return false;
        }
        if (read == 0) {
            throw new IOException("InputStream returned zero bytes");
        }
        available += read;
        return true;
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
