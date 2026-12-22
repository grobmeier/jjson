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
import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * UTF-8 tokenizer for generated readers. A cursor handles one document at a time.
 */
public abstract class JsonCursor {
    private static final VarHandle LITTLE_ENDIAN_LONG = MethodHandles.byteArrayViewVarHandle(
            long[].class, ByteOrder.LITTLE_ENDIAN);
    // Multiplying a byte by this constant repeats it in every lane of a long.
    private static final long ONES = 0x0101010101010101L;

    static final int MAX_DEPTH = 128;
    private static final int SHORT_STRING_LIMIT = 16;
    private static final int RETAINED_CHARS = 4096;
    private static final byte[] EMPTY = new byte[0];

    private byte[] source;
    private int end;
    private boolean partial;
    private final JsonReadLimits limits;
    private byte[] closing;
    private int[] skippedItems;
    private int position;
    private int textStart;
    private int textEnd;
    private boolean textIsAscii;
    private char[] decoded;
    private int decodedLength;
    // Keep at most one immutable string per UTF-16 length within a stream.
    private String[] shortStrings;
    private boolean sawStringInItem;
    private int itemLines;
    // Subtract the last line start and its UTF-8 continuation bytes from
    // the byte position to get the number of columns on that line.
    private int columnBase;
    private char[] decimalChars;
    private byte[] decimalMagnitude;

    protected JsonCursor(byte[] source) {
        this(source, JsonReadLimits.DEFAULT);
    }

    protected JsonCursor(byte[] source, JsonReadLimits limits) {
        this.source = Objects.requireNonNull(source, "source");
        end = source.length;
        this.limits = Objects.requireNonNull(limits, "limits");
    }

    /**
     * Read one root array and deliver each validated item in order.
     *
     * @param <T> the array element type
     * @param input the caller's UTF-8 stream
     * @param maxItemBytes maximum encoded size of one item in bytes
     * @param nullable whether the root itself can be null
     * @param minimum minimum item count from the schema
     * @param maximum maximum item count from the schema
     * @param readItem reads the current item from this cursor
     * @param consumer receives each item on the calling thread
     * @throws IOException if the stream fails
     */
    protected final <T> void streamArray(InputStream input, int maxItemBytes, boolean nullable,
            int minimum, int maximum, Supplier<T> readItem, Consumer<? super T> consumer) throws IOException {
        Objects.requireNonNull(input, "input");
        new JsonArrayInput(maxItemBytes).read(input, this, nullable, minimum, arrayLimit(maximum), readItem, consumer);
    }

    /**
     * Bind the item reader once. The generated factory dedicates this cursor
     * to the returned session for its entire lifetime.
     *
     * @param <T> the array element type
     * @param maxItemBytes maximum encoded size of one item in bytes
     * @param nullable whether the root itself can be null
     * @param minimum minimum item count from the schema
     * @param maximum maximum item count from the schema
     * @param readItem reads the current item from this cursor
     * @return a session that accepts one read at a time
     * @throws IllegalArgumentException if the item size limit is not positive
     */
    protected final <T> JsonArraySession<T> arraySession(int maxItemBytes, boolean nullable,
            int minimum, int maximum, Supplier<T> readItem) {
        var array = new JsonArrayInput(maxItemBytes);
        var active = new AtomicBoolean();
        int max = arrayLimit(maximum);
        return (input, consumer) -> {
            if (!active.compareAndSet(false, true)) {
                throw new IllegalStateException("A read is already active on this session");
            }
            try {
                array.read(input, this, nullable, minimum, max, readItem, consumer);
            } finally {
                array.reset();
                if (shortStrings != null) {
                    Arrays.fill(shortStrings, null);
                }
                // The cursor can still reference the last framed item.
                useItem(EMPTY, 0, 0, false);
                textIsAscii = false;
                decodedLength = -1;
                if (decoded != null && decoded.length > RETAINED_CHARS) {
                    decoded = null;
                }
                if (decimalChars != null && decimalChars.length > RETAINED_CHARS) {
                    decimalChars = null;
                }
                active.set(false);
            }
        };
    }

    final void useItem(byte[] bytes, int start, int limit, boolean partial) {
        source = bytes;
        sawStringInItem = false;
        itemLines = 0;
        columnBase = start;
        position = start;
        end = limit;
        this.partial = partial;
        textStart = 0;
        textEnd = 0;
    }

    final int itemLines() {
        return itemLines;
    }

    final int itemColumns() {
        return position - columnBase;
    }

    final int itemEnd() {
        return position;
    }

    protected static <T> List<T> copyNullableItems(List<T> values) {
        return Collections.unmodifiableList(new ArrayList<>(values));
    }

    protected static <T> Map<String, T> copyMap(Map<String, T> values) {
        return Collections.unmodifiableMap(new LinkedHashMap<>(values));
    }

    protected static <T> List<Map<String, T>> copyMapItems(List<Map<String, T>> values, boolean nullable) {
        var result = new ArrayList<Map<String, T>>(values.size());
        for (var item : values) {
            result.add(nullable && item == null ? null : copyMap(item));
        }
        return Collections.unmodifiableList(result);
    }

    protected final boolean isAsciiString() {
        return textIsAscii;
    }

    protected final int firstNameByte() {
        return textStart < textEnd ? source[textStart] & 0xff : -1;
    }

    final String keyAt(int start) {
        position = start;
        return readString();
    }

    protected final String readString() {
        return readString(limits.maxStringLength());
    }

    private String readString(int maxLength) {
        if (!take('"')) {
            throw typeError("string", "Expected a string");
        }
        boolean escaped = scanQuoted(maxLength, true);
        int size = decodedLength < 0 ? textEnd - textStart : decodedLength;
        if (size == 0) {
            return "";
        }
        // Avoid the table for simple streams with one ASCII string per item.
        // Validate every token before considering a previously decoded value.
        if (!partial || size > SHORT_STRING_LIMIT) {
            return decodeString(escaped);
        }
        if (shortStrings == null) {
            if (decodedLength < 0 && !sawStringInItem) {
                sawStringInItem = true;
                return decodeString(escaped);
            }
            shortStrings = new String[SHORT_STRING_LIMIT];
        }
        String previous = shortStrings[size - 1];
        if (previous != null && sameText(previous)) {
            return previous;
        }
        return shortStrings[size - 1] = decodeString(escaped);
    }

    private boolean sameText(String previous) {
        if (decodedLength < 0) {
            return matches(previous);
        }
        for (int i = 0; i < decodedLength; i++) {
            if (previous.charAt(i) != decoded[i]) {
                return false;
            }
        }
        return true;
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
        if (ancestors >= limits.maxDepth()) {
            whitespace();
            throw failure(Code.DEPTH, "Maximum JSON nesting depth exceeded", position);
        }
    }

    protected final void finish() {
        whitespace();
        if (position != end) {
            throw error("Unexpected data after the JSON document");
        }
    }

    protected final int mark(int seen, int field) {
        return (int) mark((long) seen, field & 31);
    }

    protected final long mark(long seen, int bit) {
        long flag = 1L << bit;
        if ((seen & flag) != 0) {
            throw duplicateMember();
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
        return readSizedString(0, limit);
    }

    protected final String readSizedString(int min, int max) {
        String value = readString(Math.min(max, limits.maxStringLength()));
        if (min > 0 && value.codePointCount(0, value.length()) < min) {
            throw failure(Code.MIN_LENGTH, "Minimum string length not met", textStart - 1);
        }
        return value;
    }

    protected final int valueOffset() {
        whitespace();
        return position;
    }

    protected final JsonReadException enumMismatch(int offset) {
        return failure(Code.ENUM, "Value is outside the allowed set", offset);
    }

    protected final JsonReadException constMismatch(int offset) {
        return failure(Code.CONST, "Value differs from the required constant", offset);
    }

    protected final int arrayLimit(int schemaMax) {
        return Math.min(schemaMax, limits.maxArrayItems());
    }

    protected final JsonReadException tooFewItems() {
        return failure(Code.MIN_ITEMS, "Minimum array length not met", position - 1);
    }

    protected final JsonReadException tooManyItems() {
        whitespace();
        if (peek() < 0 || peek() == ']') {
            return error("Expected an array item");
        }
        return failure(Code.MAX_ITEMS, "Maximum array length exceeded", position);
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
        throw typeError("boolean", "Expected a boolean");
    }

    protected final BigDecimal readDecimal() {
        whitespace();
        return decimal("number");
    }

    private BigDecimal decimal(String expected) {
        int start = position;
        int first = peek();
        if (first != '-' && (first < '0' || first > '9')) {
            throw typeError(expected, "Expected a JSON digit");
        }
        number();
        return decimalValue(start);
    }

    // Convert a token that number() has already validated.
    private BigDecimal decimalValue(int start) {
        int first = source[start];
        // The token is valid. Up to 18 digits fit in a signed long and 38 fit in 127 bits.
        int p = first == '-' ? start + 1 : start;
        int dot = -1;
        int digits = 0;
        long low = 0;
        long high = 0;
        while (p < position) {
            int ch = source[p];
            if (ch == '.') {
                dot = p;
            } else if (ch == 'e' || ch == 'E') {
                break;
            } else if (++digits <= 18) {
                low = low * 10 + (ch - '0');
            } else {
                if (digits > 38) {
                    return parseDecimalText(start);
                }
                // Multiply the low word by ten in two halves, then carry into high.
                long lower = (low & 0xffff_ffffL) * 10 + (ch - '0');
                long upper = (low >>> 32) * 10 + (lower >>> 32);
                low = (upper << 32) | (lower & 0xffff_ffffL);
                high = high * 10 + (upper >>> 32);
            }
            p++;
        }
        int scale = dot < 0 ? 0 : p - dot - 1;
        if (p < position) {
            p++;
            boolean negative = source[p] == '-';
            if (negative || source[p] == '+') {
                p++;
            }
            // Nine exponent digits and at most 38 fractional digits cannot overflow scale.
            // Let the JDK apply its own range rules to larger exponents.
            if (position - p > 9) {
                return parseDecimalText(start);
            }
            int power = 0;
            while (p < position) {
                power = power * 10 + (source[p++] - '0');
            }
            scale += negative ? power : -power;
        }
        if (high == 0 && low >= 0) {
            return BigDecimal.valueOf(first == '-' ? -low : low, scale);
        }
        // BigInteger copies the big-endian magnitude, so the next value can reuse it.
        if (decimalMagnitude == null) {
            decimalMagnitude = new byte[16];
        }
        LITTLE_ENDIAN_LONG.set(decimalMagnitude, 0, Long.reverseBytes(high));
        LITTLE_ENDIAN_LONG.set(decimalMagnitude, 8, Long.reverseBytes(low));
        return new BigDecimal(new BigInteger(first == '-' ? -1 : 1, decimalMagnitude), scale);
    }

    // The common case is a short integer or decimal without an exponent.
    // Leave position at the start on fallback so number() diagnoses the original token.
    final Number dynamicNumber(int limit) {
        int start = position;
        boolean negative = source[start] == '-';
        int first = negative ? start + 1 : start;
        if (first < end && source[first] >= '0' && source[first] <= '9') {
            int stop = first + Math.min(end - first, 18);
            long digits = source[first] - '0';
            int p = first + 1;
            if (digits != 0) {
                while (p < stop && source[p] >= '0' && source[p] <= '9') {
                    digits = digits * 10 + (source[p++] - '0');
                }
            }
            int fraction = 0;
            if (p < stop && source[p] == '.') {
                fraction = ++p;
                while (p < stop && source[p] >= '0' && source[p] <= '9') {
                    digits = digits * 10 + (source[p++] - '0');
                }
            }
            if (p != fraction && p - start <= limit && (p == end || isDelimiter(source[p]))) {
                position = p;
                long value = negative ? -digits : digits;
                if (fraction != 0) return BigDecimal.valueOf(value, p - fraction);
                if ((int) value == value) return (int) value;
                return value;
            }
        }
        return generalNumber(start, limit);
    }

    private static boolean isDelimiter(byte b) {
        return b == ',' || b == '}' || b == ']' || b == ' ' || b == '\t' || b == '\n' || b == '\r';
    }

    private Number generalNumber(int start, int limit) {
        number();
        if (position - start > limit) {
            throw failure(Code.MAX_NUMBER_LENGTH, "Number too long", start);
        }
        int i = source[start] == '-' ? start + 1 : start;
        while (i < position && source[i] >= '0' && source[i] <= '9') i++;
        if (i == position) {
            BigInteger n = new BigInteger(new String(source, start, position - start, StandardCharsets.US_ASCII));
            if (n.bitLength() < Integer.SIZE) return n.intValue();
            if (n.bitLength() < Long.SIZE) return n.longValue();
            return n;
        }
        BigDecimal value = decimalValue(start);
        if ((long) value.precision() - value.scale() - 1 > Integer.MAX_VALUE) {
            throw failure(Code.DECIMAL_RANGE, "Decimal outside supported range", start);
        }
        return value;
    }

    private BigDecimal parseDecimalText(int start) {
        // The token is validated ASCII. Keep the last decoded member name intact.
        int length = position - start;
        decimalChars = copyAscii(decimalChars, start, length);
        try {
            return new BigDecimal(decimalChars, 0, length);
        } catch (NumberFormatException failure) {
            throw failure(Code.DECIMAL_RANGE, "Number exceeds the supported decimal range", start);
        }
    }

    /** Read a signed 32-bit integer token. A decimal point or exponent changes the token type. */
    protected final int readInt32() {
        int start = valueOffset();
        int first = peek();
        if (first != '-' && (first < '0' || first > '9')) {
            throw typeError("integer", "Expected an integer token");
        }
        boolean negative = first == '-';
        int digitsStart = negative ? start + 1 : start;
        int i = digitsStart;
        long magnitude = 0;
        // Eleven digits always exceed the range. Continue scanning to distinguish fractions.
        while (i < end && source[i] >= '0' && source[i] <= '9') {
            if (i - digitsStart < 11) {
                magnitude = magnitude * 10 + source[i] - '0';
            }
            i++;
        }
        if (i == digitsStart || (i - digitsStart > 1 && source[digitsStart] == '0')) {
            position = i == digitsStart ? i : digitsStart + 1;
            throw error("Invalid integer token");
        }
        if (i < end && (source[i] == '.' || source[i] == 'e' || source[i] == 'E')) {
            // Validate malformed fractions and exponents before reporting a type mismatch.
            numberEnd(start);
            throw typeError("integer", "Expected an integer token");
        }
        long value = negative ? -magnitude : magnitude;
        if ((int) value != value) {
            throw failure(Code.INTEGER_RANGE, "Expected a signed 32-bit integer", start);
        }
        position = i;
        return (int) value;
    }

    /** Read a signed 64-bit integer token with inclusive bounds. */
    protected final long readIntegerToken(long min, long max) {
        int start = valueOffset();
        int first = peek();
        if (first != '-' && (first < '0' || first > '9')) {
            throw typeError("integer", "Expected an integer token");
        }
        // Validate the entire number before distinguishing type, overflow and component bounds.
        int stop = numberEnd(start);
        if (stop < end && !isDelimiter(source[stop])) {
            position = stop;
            throw error("Invalid integer token");
        }
        boolean negative = first == '-';
        // Accumulate negatively so Long.MIN_VALUE fits. Keep checking for a decimal or exponent on overflow.
        long limit = negative ? Long.MIN_VALUE : -Long.MAX_VALUE;
        long value = 0;
        boolean overflow = false;
        for (int i = negative ? start + 1 : start; i < stop; i++) {
            int digit = source[i] - '0';
            if (digit < 0 || digit > 9) {
                throw typeError("integer", "Expected an integer token");
            }
            if (value < limit / 10 || value * 10 < limit + digit) {
                overflow = true;
            } else if (!overflow) {
                value = value * 10 - digit;
            }
        }
        if (overflow) throw failure(Code.INTEGER_RANGE, "Expected a signed 64-bit integer", start);
        if (!negative) value = -value;
        if (value < min) throw failure(Code.MINIMUM, "Number below the lower bound", start);
        if (value > max) throw failure(Code.MAXIMUM, "Number above the upper bound", start);
        position = stop;
        return value;
    }

    protected final long readInteger() {
        // Up to 18 digits fit in a long. Let the existing exact conversion handle
        // larger tokens, fractions, exponents and malformed input.
        int i = valueOffset();
        boolean negative = peek() == '-';
        if (negative) {
            i++;
        }
        int start = i;
        long value = 0;
        while (i < end && source[i] >= '0' && source[i] <= '9') {
            if (i - start == 18 || (i > start && source[start] == '0')) {
                return readInteger(null, false, null, false);
            }
            value = value * 10 + (source[i++] - '0');
        }
        if (i > start && (i == end || (source[i] != '.' && source[i] != 'e' && source[i] != 'E'))) {
            position = i;
            return negative ? -value : value;
        }
        return readInteger(null, false, null, false);
    }

    protected final BigDecimal readDecimal(BigDecimal lower, boolean excludeLower,
            BigDecimal upper, boolean excludeUpper) {
        int start = valueOffset();
        BigDecimal value = decimal("number");
        checkBounds(value, start, lower, excludeLower, upper, excludeUpper);
        return value;
    }

    protected final long readInteger(BigDecimal lower, boolean excludeLower, BigDecimal upper, boolean excludeUpper) {
        int start = valueOffset();
        BigDecimal value = decimal("integer");
        try {
            long result = value.longValueExact();
            checkBounds(value, start, lower, excludeLower, upper, excludeUpper);
            return result;
        } catch (ArithmeticException failure) {
            throw failure(Code.INTEGER_RANGE, "Expected a signed 64-bit integer", start);
        }
    }

    private void checkBounds(BigDecimal value, int start, BigDecimal lower, boolean excludeLower,
            BigDecimal upper, boolean excludeUpper) {
        if (lower != null && value.compareTo(lower) < (excludeLower ? 1 : 0)) {
            throw failure(excludeLower ? Code.EXCLUSIVE_MINIMUM : Code.MINIMUM, "Number below the lower bound", start);
        }
        if (upper != null && value.compareTo(upper) > (excludeUpper ? -1 : 0)) {
            throw failure(excludeUpper ? Code.EXCLUSIVE_MAXIMUM : Code.MAXIMUM, "Number above the upper bound", start);
        }
    }

    // Up to six ASCII bytes and both quotes fit in one word. Match the colon separately.
    // Zero cannot match a quoted name. Defer short windows and tighter limits to scanString.
    protected final long nameWord() {
        return valueOffset() <= end - Long.BYTES && limits.maxStringLength() >= 6
                ? (long) LITTLE_ENDIAN_LONG.get(source, position) : 0L;
    }

    protected final int acceptName(int length, int field) {
        textStart = position + 1;
        textEnd = textStart + length;
        position = textEnd + 1;
        expect(':');
        textIsAscii = true;
        decodedLength = -1;
        return field;
    }

    /**
     * Skip a plain ASCII name if none of the direct comparisons matched.
     *
     * @param word the result of {@link #nameWord()} at the current position
     * @return true if this method consumed the name and colon
     */
    protected final boolean skipUnmatchedName(long word) {
        if ((byte) word != '"') {
            return false;
        }
        int stop = shortStringEnd(position + 1);
        if (stop < 0) {
            return false;
        }
        if (stop < end && source[stop] == ':') {
            position = stop + 1;
        } else {
            position = stop;
            expect(':');
        }
        return true;
    }

    // Only the first special byte matters. An escape or a non-ASCII byte
    // needs the normal scanner. Leave the cursor unchanged on fallback.
    private int shortStringEnd(int start) {
        if (start > end - Long.BYTES) {
            return -1;
        }
        int length = Long.numberOfTrailingZeros(specialBytes(source, start)) / Byte.SIZE;
        if (length >= Long.BYTES || length > limits.maxStringLength() || source[start + length] != '"') {
            return -1;
        }
        return start + length + 1;
    }

    protected final boolean scanString() {
        expect('"');
        return scanQuoted(limits.maxStringLength(), true);
    }

    // Stop at the first special byte or the start of the final partial word.
    static int skipPlainBlocks(byte[] input, int p, int end) {
        while (p <= end - Long.BYTES) {
            long special = specialBytes(input, p);
            if (special != 0) {
                return p + Long.numberOfTrailingZeros(special) / Byte.SIZE;
            }
            p += Long.BYTES;
        }
        return p;
    }

    static long specialBytes(byte[] input, int at) {
        long bytes = (long) LITTLE_ENDIAN_LONG.get(input, at);
        return (bytes & (0x80 * ONES)) | zeroBytes(bytes & (0xe0 * ONES))
                | zeroBytes(bytes ^ ('"' * ONES)) | zeroBytes(bytes ^ ('\\' * ONES));
    }

    private void skipStringBody() {
        if (limits.maxStringLength() == Integer.MAX_VALUE) {
            skipUnboundedString();
        } else {
            scanQuoted(limits.maxStringLength(), false);
        }
    }

    private boolean scanQuoted(int maxLength, boolean capture) {
        textStart = position;
        textIsAscii = true;
        decodedLength = -1;
        while (position < end) {
            if (position <= end - Long.BYTES) {
                long special = specialBytes(source, position);
                if (special == 0) {
                    position += Long.BYTES;
                    continue;
                }
                // Little-endian order maps the first special byte to the lowest set bit.
                position += Long.numberOfTrailingZeros(special) / Byte.SIZE;
            }
            int value = source[position] & 0xff;
            if (value == '"') {
                textEnd = position++;
                if (textEnd - textStart > maxLength) {
                    throw lengthError();
                }
                return false;
            }
            if (value == '\\' || value < 0x20 || value >= 0x80) {
                return scanMixed(maxLength, capture);
            }
            position++;
        }
        throw error("Unterminated string");
    }

    // Scan the plain prefix once. Validate the rest byte by byte to avoid
    // overlapping word loads on consecutive UTF-8 characters.
    private void skipUnboundedString() {
        int p = position;
        while (p <= end - Long.BYTES && specialBytes(source, p) == 0) {
            p += Long.BYTES;
        }
        while (p < end) {
            int value = source[p++];
            if (value < 0) {
                p = utf8End(value & 0xff, p);
            } else if (value == '"') {
                position = p;
                return;
            } else if (value == '\\') {
                position = p;
                readEscape();
                p = position;
            } else if (value < 0x20) {
                position = p;
                throw failure(Code.SYNTAX, "Unescaped control character in string", p - 1);
            }
        }
        position = p;
        throw error("Unterminated string");
    }

    // Decode as we validate. Count code points for bounded strings even when skipped.
    private boolean scanMixed(int maxLength, boolean capture) {
        int length = position - textStart;
        int points = length;
        char[] chars = null;
        if (capture && points <= maxLength) {
            chars = copyAscii(decoded, textStart, length);
            decoded = chars;
        }
        boolean escaped = false;
        boolean highSurrogate = false;
        while (position < end) {
            int value = source[position++] & 0xff;
            if (value == '"') {
                textEnd = position - 1;
                // Validate the entire token before reporting a length error.
                if (points > maxLength) {
                    throw lengthError();
                }
                decodedLength = length;
                return escaped;
            }
            if (value == '\\') {
                escaped = true;
                value = readEscape();
            } else if (value >= 0x80) {
                textIsAscii = false;
                value = readUtf8(value);
            } else if (value < 0x20) {
                throw failure(Code.SYNTAX, "Unescaped control character in string", position - 1);
            }

            if (maxLength != Integer.MAX_VALUE) {
                if (!highSurrogate || value < 0xdc00 || value > 0xdfff) {
                    points++;
                }
                highSurrogate = value >= 0xd800 && value <= 0xdbff;
                if (points > maxLength) {
                    chars = null;
                }
            }
            if (chars != null) {
                if (length > chars.length - 2) {
                    // The decoded UTF-16 length cannot exceed the encoded byte count.
                    int capacity = (int) Math.min((long) chars.length * 2, end - textStart);
                    chars = Arrays.copyOf(chars, capacity);
                    decoded = chars;
                }
                if (value >= Character.MIN_SUPPLEMENTARY_CODE_POINT) {
                    chars[length++] = Character.highSurrogate(value);
                    chars[length++] = Character.lowSurrogate(value);
                } else {
                    chars[length++] = (char) value;
                }
            }
        }
        throw error("Unterminated string");
    }

    private char[] copyAscii(char[] buffer, int start, int length) {
        if (buffer == null || length > buffer.length) {
            // Reserve room for a short suffix without overflowing the input length.
            buffer = new char[Math.max(64, length + Math.min(32, end - position))];
        }
        for (int i = 0; i < length; i++) {
            buffer[i] = (char) source[start + i];
        }
        return buffer;
    }

    private JsonReadException lengthError() {
        return failure(Code.MAX_LENGTH, "Maximum string length exceeded", textStart - 1);
    }

    private int readEscape() {
        int escape = next();
        return switch (escape) {
            case '"', '\\', '/' -> escape;
            case 'b' -> '\b';
            case 'f' -> '\f';
            case 'n' -> '\n';
            case 'r' -> '\r';
            case 't' -> '\t';
            case 'u' -> (hexDigit() << 12) | (hexDigit() << 8) | (hexDigit() << 4) | hexDigit();
            default -> throw failure(Code.SYNTAX, "Invalid string escape", position - 1);
        };
    }

    private int hexDigit() {
        int digit = Character.digit(next(), 16);
        if (digit < 0) {
            throw failure(Code.SYNTAX, "Invalid Unicode escape", position - 1);
        }
        return digit;
    }

    private static long zeroBytes(long bytes) {
        // A borrow can flag a later byte. Only the first matching byte is used.
        return (bytes - ONES) & ~bytes & (0x80 * ONES);
    }

    private int readUtf8(int first) {
        int p = position;
        position = utf8End(first, p);
        int second = source[p] & 0x3f;
        if (first < 0xe0) {
            return ((first & 0x1f) << 6) | second;
        }
        int third = source[p + 1] & 0x3f;
        if (first < 0xf0) {
            return ((first & 0xf) << 12) | (second << 6) | third;
        }
        return ((first & 7) << 18) | (second << 12) | (third << 6) | (source[p + 2] & 0x3f);
    }

    // Validate skipped and selected strings with the same byte ranges.
    private int utf8End(int first, int p) {
        if (first < 0xc2 || first > 0xf4) {
            position = p;
            throw failure(Code.SYNTAX, "Invalid UTF-8 in string", p - 1);
        }
        int second = continuationByte(p, true);
        // Account for all continuation bytes in one update. Only a complete
        // item commits its column count to the stream.
        columnBase += first < 0xe0 ? 1 : first < 0xf0 ? 2 : 3;
        if (first < 0xe0) {
            return p + 1;
        }
        if (first < 0xf0) {
            if ((first == 0xe0 && second < 0xa0) || (first == 0xed && second > 0x9f)) {
                throw invalidSecond(p);
            }
            continuationByte(p + 1, false);
            return p + 2;
        }
        if ((first == 0xf0 && second < 0x90) || (first == 0xf4 && second > 0x8f)) {
            throw invalidSecond(p);
        }
        continuationByte(p + 1, false);
        continuationByte(p + 2, false);
        return p + 3;
    }

    private JsonReadException invalidSecond(int p) {
        position = p + 1;
        return failure(Code.SYNTAX, "Invalid UTF-8 in string", p);
    }

    private int continuationByte(int at, boolean second) {
        if (at == end) {
            position = at;
            throw error("Unexpected end of input");
        }
        int value = source[at] & 0xff;
        if ((value & 0xc0) != 0x80) {
            String message = second ? "Invalid UTF-8 in string" : "Invalid UTF-8 continuation byte";
            position = at + 1;
            throw failure(Code.SYNTAX, message, at);
        }
        return value;
    }

    // Keep the signature for existing generated readers. The scan now decodes escapes.
    protected final String decodeString(boolean escaped) {
        if (decodedLength < 0) {
            return new String(source, textStart, textEnd - textStart, StandardCharsets.ISO_8859_1);
        }
        return new String(decoded, 0, decodedLength);
    }

    protected final void skipValue(int ancestors) {
        int levels = 0;
        while (true) {
            whitespace();
            int value = peek();
            if (value == '{' || value == '[') {
                checkDepth(ancestors + levels);
                position++;
                int close = value == '{' ? '}' : ']';
                int count = value == '[' ? skipScalarPrefix() : 0;
                // After a comma, a closing bracket cannot denote an empty array.
                if (count >= 0 && (count != 0 || !take(close))) {
                    if (closing == null) {
                        closing = new byte[limits.maxDepth()];
                        if (limits.maxArrayItems() != Integer.MAX_VALUE) {
                            skippedItems = new int[limits.maxDepth()];
                        }
                    }
                    closing[levels] = (byte) close;
                    if (skippedItems != null) {
                        skippedItems[levels] = count;
                    }
                    prepareMember(close, levels);
                    levels++;
                    continue;
                }
            } else {
                switch (value) {
                    case '"' -> {
                        position++;
                        skipStringBody();
                    }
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
                    prepareMember(close, levels - 1);
                    break;
                } else {
                    throw failure(Code.SYNTAX, "Expected a container separator", position - 1);
                }
            }
            if (levels == 0) {
                return;
            }
        }
    }

    // A negative result means the closing bracket was consumed. Otherwise
    // resume at the next item and keep the number of items already checked.
    private int skipScalarPrefix() {
        int p = position;
        int count = 0;
        while (p <= end - Long.BYTES && count < limits.maxArrayItems()) {
            int stop;
            int first = source[p];
            if (first == '"') {
                stop = shortStringEnd(p + 1);
                if (stop < 0) {
                    break;
                }
            } else if (first == '-' || (first >= '0' && first <= '9')) {
                stop = numberEnd(p);
            } else {
                int length = literalLength(p);
                if (length == 0) {
                    break;
                }
                stop = p + length;
            }
            if (stop == end) {
                break;
            }
            int delimiter = source[stop];
            if (delimiter == ']') {
                position = stop + 1;
                return -1;
            }
            if (delimiter != ',') {
                break;
            }
            count++;
            p = stop + 1;
            while (p < end && source[p] == ' ') {
                p++;
            }
        }
        position = p;
        return count;
    }

    private void prepareMember(int close, int level) {
        if (close == '}') {
            expect('"');
            int stop = shortStringEnd(position);
            if (stop < 0) {
                skipStringBody();
            } else {
                position = stop;
            }
            expect(':');
        } else if (skippedItems != null && skippedItems[level]++ >= limits.maxArrayItems()) {
            throw tooManyItems();
        }
    }

    // Validate the same grammar for selected and skipped values. Report the first missing digit.
    private void number() {
        position = numberEnd(position);
    }

    private int numberEnd(int p) {
        if (p < end && source[p] == '-') {
            p++;
        }
        p = p < end && source[p] == '0' ? p + 1 : digits(p);
        if (p < end && source[p] == '.') {
            p = digits(p + 1);
        }
        if (p < end && (source[p] == 'e' || source[p] == 'E')) {
            p++;
            if (p < end && (source[p] == '+' || source[p] == '-')) {
                p++;
            }
            p = digits(p);
        }
        return p;
    }

    private int digits(int p) {
        int start = p;
        while (p < end && source[p] >= '0' && source[p] <= '9') {
            p++;
        }
        if (p == start) {
            position = p;
            throw error("Expected a JSON digit");
        }
        return p;
    }

    private int literalLength(int p) {
        // Little-endian prefixes for true, null and false.
        int prefix = (int) (long) LITTLE_ENDIAN_LONG.get(source, p);
        if (prefix == 0x65757274 || prefix == 0x6c6c756e) {
            return 4;
        }
        return prefix == 0x736c6166 && source[p + 4] == 'e' ? 5 : 0;
    }

    private void literal(String word) {
        // The caller already matched the first byte, which identifies the literal.
        if (position <= end - Long.BYTES) {
            int length = literalLength(position);
            if (length != 0) {
                position += length;
                return;
            }
        }
        // Keep the exact error offset for incomplete or incorrect spellings.
        position++;
        for (int i = 1; i < word.length(); i++) {
            if (!takeRaw(word.charAt(i))) {
                throw error("Invalid JSON literal");
            }
        }
    }

    protected final void expect(int ch) {
        if (!take(ch)) {
            if (ch == '{' || ch == '[') {
                throw typeError(ch == '{' ? "object" : "array", "Expected " + (char) ch);
            }
            throw error("Expected " + (char) ch);
        }
    }

    protected final boolean take(int ch) {
        whitespace();
        return takeRaw(ch);
    }

    private boolean takeRaw(int ch) {
        if (peek() != ch) {
            return false;
        }
        position++;
        return true;
    }

    private void whitespace() {
        int p = position;
        while (p < end) {
            int ch = source[p];
            if (ch == ' ' || ch == '\t') {
                p++;
            } else if (ch == '\n' || ch == '\r') {
                p++;
                if (ch == '\r' && p < end && source[p] == '\n') {
                    p++;
                }
                itemLines++;
                columnBase = p;
                p = skipIndent(source, p, end);
            } else {
                break;
            }
        }
        position = p;
    }

    static int skipIndent(byte[] input, int p, int end) {
        if (p <= end - Long.BYTES && (long) LITTLE_ENDIAN_LONG.get(input, p) == ' ' * ONES) {
            p += Long.BYTES;
        }
        while (p < end && input[p] == ' ') {
            p++;
        }
        return p;
    }

    private int peek() {
        return position < end ? source[position] & 0xff : -1;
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
        if (partial && position == end) {
            throw JsonArrayInput.NEED_BYTES;
        }
        return failure(Code.SYNTAX, message, position);
    }

    private byte[] diagnosticSource() {
        // A window can end inside any token. Diagnose only after framing the complete item.
        if (partial) {
            throw JsonArrayInput.NEED_ITEM;
        }
        return source;
    }

    private JsonReadException failure(Code code, String message, int offset) {
        return JsonLocation.failure(message, code, diagnosticSource(), offset, null, null, null);
    }

    static String tokenType(int token) {
        if (token == '-' || (token >= '0' && token <= '9')) {
            return "number";
        }
        return switch (token) {
            case '"' -> "string";
            case 't', 'f' -> "boolean";
            case 'n' -> "null";
            case '{' -> "object";
            case '[' -> "array";
            default -> null;
        };
    }

    private JsonReadException typeError(String expected, String message) {
        String actual = tokenType(peek());
        return actual == null ? error(message)
                : JsonLocation.failure(message, Code.TYPE, diagnosticSource(), position, null, expected, actual);
    }

    private JsonReadException memberError(Code code, String message) {
        if (textStart == 0) {
            return failure(code, message, position);
        }
        return JsonLocation.failure(message, code, diagnosticSource(), textStart - 1, decodeString(true), null, null);
    }

    protected final JsonReadException duplicateMember() {
        return memberError(Code.DUPLICATE, "Duplicate projected member");
    }

    protected final JsonReadException unexpectedMember() {
        return memberError(Code.ADDITIONAL_PROPERTY, "Unexpected member");
    }

    protected final JsonReadException missingMember(String name) {
        return JsonLocation.failure("Missing required member " + name, Code.REQUIRED,
                diagnosticSource(), position - 1, name, null, null);
    }
}
