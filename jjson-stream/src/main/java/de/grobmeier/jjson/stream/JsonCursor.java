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

import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;
import java.math.BigDecimal;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

/**
 * UTF-8 tokenizer for generated readers. A cursor belongs to one read and
 * keeps the input bytes until that read finishes.
 */
public abstract class JsonCursor {
    private static final VarHandle ASCII_WORD = MethodHandles.byteArrayViewVarHandle(
            long[].class, ByteOrder.nativeOrder());
    private static final long BYTE_HIGH_BITS = 0x8080808080808080L;
    private static final long BYTE_LOW_BITS = 0x0101010101010101L;
    private static final long BYTE_TOP_THREE_BITS = 0xe0e0e0e0e0e0e0e0L;
    private static final long BYTE_QUOTES = 0x2222222222222222L;
    private static final long BYTE_BACKSLASHES = 0x5c5c5c5c5c5c5c5cL;

    private static final int MAX_DEPTH = 128;

    private final byte[] source;
    private final byte[] closing = new byte[MAX_DEPTH];
    private int position;
    private int textStart;
    private int textEnd;
    private boolean textIsAscii;

    protected JsonCursor(byte[] source) {
        this.source = Objects.requireNonNull(source, "source");
    }

    protected static <T> List<T> copyNullableItems(List<T> values) {
        return Collections.unmodifiableList(new ArrayList<>(values));
    }

    protected final boolean isAsciiString() {
        return textIsAscii;
    }

    protected final int firstNameByte() {
        return textStart < textEnd ? source[textStart] & 0xff : -1;
    }

    protected final String readString() {
        return decodeString(scanString());
    }

    protected final boolean takeNull() {
        whitespace();
        if (peek() != 'n') {
            return false;
        }
        literal("null");
        return true;
    }

    protected final void checkDepth(int ancestors) {
        if (ancestors >= MAX_DEPTH) {
            throw error("Maximum JSON nesting depth exceeded");
        }
    }

    protected final void finish() {
        whitespace();
        if (position != source.length) {
            throw error("Unexpected data after the JSON document");
        }
    }

    protected final int mark(int seen, int field) {
        int flag = 1 << field;
        if ((seen & flag) != 0) {
            throw error("Duplicate projected member");
        }
        return seen | flag;
    }

    protected final long mark(long seen, int bit) {
        long flag = 1L << bit;
        if ((seen & flag) != 0) {
            throw error("Duplicate projected member");
        }
        return seen | flag;
    }

    protected final boolean matches(String field) {
        if (textEnd - textStart != field.length()) {
            return false;
        }
        for (int i = 0; i < field.length(); i++) {
            if (source[textStart + i] != field.charAt(i)) {
                return false;
            }
        }
        return true;
    }

    protected final String readStringOrNull() {
        return takeNull() ? null : readString();
    }

    protected final String readLimitedString(int limit, String field) {
        String value = readString();
        if (value.length() > limit && value.codePointCount(0, value.length()) > limit) {
            throw error("Maximum string length exceeded for " + field);
        }
        return value;
    }

    protected final boolean readBoolean() {
        whitespace();
        if (peek() == 't') {
            literal("true");
            return true;
        }
        if (peek() == 'f') {
            literal("false");
            return false;
        }
        throw error("Expected a boolean");
    }

    protected final BigDecimal readDecimal() {
        whitespace();
        int start = position;
        number();
        try {
            return new BigDecimal(new String(source, start, position - start, StandardCharsets.US_ASCII));
        } catch (NumberFormatException failure) {
            throw error("Number exceeds the supported decimal range");
        }
    }

    protected final long readInteger() {
        try {
            return readDecimal().longValueExact();
        } catch (ArithmeticException failure) {
            throw error("Expected a signed 64-bit integer");
        }
    }

    protected final boolean scanString() {
        expect('"');
        textStart = position;
        boolean escaped = false;
        textIsAscii = true;
        while (position < source.length) {
            int end = position + Math.min(Long.BYTES, source.length - position);
            if (end - position == Long.BYTES && isPlainAscii((long) ASCII_WORD.get(source, position))) {
                position = end;
                continue;
            }
            do {
                int value = source[position++] & 0xff;
                if (value == '"') {
                    textEnd = position - 1;
                    return escaped;
                }
                if (value == '\\') {
                    escaped = true;
                    switch (next()) {
                        case '"', '\\', '/', 'b', 'f', 'n', 'r', 't' -> { }
                        case 'u' -> {
                            for (int i = 0; i < 4; i++) {
                                if (Character.digit(next(), 16) < 0) {
                                    throw error("Invalid Unicode escape");
                                }
                            }
                        }
                        default -> throw error("Invalid string escape");
                    }
                } else if (value < 0x20) {
                    throw error("Unescaped control character in string");
                } else if (value >= 0x80) {
                    textIsAscii = false;
                    validateUtf8(value);
                }
            } while (position < end);
        }
        throw error("Unterminated string");
    }

    private static boolean isPlainAscii(long bytes) {
        // Leave control bytes, non-ASCII bytes, quotes, and escapes to the scalar loop.
        return (bytes & BYTE_HIGH_BITS) == 0
                && !hasZeroByte(bytes & BYTE_TOP_THREE_BITS)
                && !hasZeroByte(bytes ^ BYTE_QUOTES)
                && !hasZeroByte(bytes ^ BYTE_BACKSLASHES);
    }

    private static boolean hasZeroByte(long bytes) {
        return ((bytes - BYTE_LOW_BITS) & ~bytes & BYTE_HIGH_BITS) != 0;
    }

    private void validateUtf8(int first) {
        int second = next();
        if (first < 0xc2 || first > 0xf4 || second < 0x80 || second > 0xbf
                || (first == 0xe0 && second < 0xa0) || (first == 0xed && second > 0x9f)
                || (first == 0xf0 && second < 0x90) || (first == 0xf4 && second > 0x8f)) {
            throw error("Invalid UTF-8 in string");
        }
        if (first >= 0xe0) {
            continuation();
        }
        if (first >= 0xf0) {
            continuation();
        }
    }

    private void continuation() {
        int value = next();
        if (value < 0x80 || value > 0xbf) {
            throw error("Invalid UTF-8 continuation byte");
        }
    }

    protected final String decodeString(boolean escaped) {
        var charset = textIsAscii ? StandardCharsets.ISO_8859_1 : StandardCharsets.UTF_8;
        String text = new String(source, textStart, textEnd - textStart, charset);
        if (!escaped) {
            return text;
        }
        var decoded = new StringBuilder(text.length());
        for (int i = 0; i < text.length(); i++) {
            char value = text.charAt(i);
            if (value != '\\') {
                decoded.append(value);
                continue;
            }
            char escape = text.charAt(++i);
            switch (escape) {
                case 'b' -> decoded.append('\b');
                case 'f' -> decoded.append('\f');
                case 'n' -> decoded.append('\n');
                case 'r' -> decoded.append('\r');
                case 't' -> decoded.append('\t');
                case 'u' -> {
                    int code = Integer.parseInt(text, i + 1, i + 5, 16);
                    decoded.append((char) code);
                    i += 4;
                }
                default -> decoded.append(escape);
            }
        }
        return decoded.toString();
    }

    protected final void skipValue(int ancestors) {
        int levels = 0;
        while (true) {
            whitespace();
            int value = peek();
            if (value == '{' || value == '[') {
                position++;
                if (ancestors + levels >= MAX_DEPTH) {
                    throw error("Maximum JSON nesting depth exceeded");
                }
                int close = value == '{' ? '}' : ']';
                if (!take(close)) {
                    closing[levels++] = (byte) close;
                    prepareMember(close);
                    continue;
                }
            } else {
                switch (value) {
                    case '"' -> scanString();
                    case 't' -> literal("true");
                    case 'f' -> literal("false");
                    case 'n' -> literal("null");
                    default -> number();
                }
            }
            while (levels > 0) {
                whitespace();
                int separator = next();
                int close = closing[levels - 1];
                if (separator == close) {
                    levels--;
                } else if (separator == ',') {
                    prepareMember(close);
                    break;
                } else {
                    throw error("Expected a container separator");
                }
            }
            if (levels == 0) {
                return;
            }
        }
    }

    private void prepareMember(int close) {
        if (close == '}') {
            scanString();
            expect(':');
        }
    }

    private void number() {
        takeRaw('-');
        if (!takeRaw('0')) {
            digits();
        }
        if (takeRaw('.')) {
            digits();
        }
        if (takeRaw('e') || takeRaw('E')) {
            if (!takeRaw('+')) {
                takeRaw('-');
            }
            digits();
        }
    }

    private void digits() {
        int start = position;
        while (peek() >= '0' && peek() <= '9') {
            position++;
        }
        if (start == position) {
            throw error("Expected a JSON digit");
        }
    }

    private void literal(String word) {
        for (int i = 0; i < word.length(); i++) {
            if (!takeRaw(word.charAt(i))) {
                throw error("Invalid JSON literal");
            }
        }
    }

    protected final void expect(int ch) {
        if (!take(ch)) {
            throw error("Expected " + (char) ch);
        }
    }

    protected final boolean take(int ch) {
        int value = peek();
        if (value >= 0 && value <= ' ') {
            whitespace();
            value = peek();
        }
        if (value != ch) {
            return false;
        }
        position++;
        return true;
    }

    private boolean takeRaw(int ch) {
        if (peek() != ch) {
            return false;
        }
        position++;
        return true;
    }

    private void whitespace() {
        while (true) {
            switch (peek()) {
                case ' ', '\t', '\r', '\n' -> position++;
                default -> { return; }
            }
        }
    }

    private int peek() {
        return position < source.length ? source[position] & 0xff : -1;
    }

    private int next() {
        int value = peek();
        if (value < 0) {
            throw error("Unexpected end of input");
        }
        position++;
        return value;
    }

    protected final JsonReadException error(String message) {
        return new JsonReadException(message, position);
    }
}
