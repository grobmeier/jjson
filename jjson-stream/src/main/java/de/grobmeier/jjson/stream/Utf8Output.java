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

import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.Arrays;

/** Shared bounded UTF-8 encoding for dynamic values and generated HTTP responses. */
abstract class Utf8Output {
    private static final String HEX = "0123456789abcdef";
    private static final boolean[] PLAIN = new boolean[128];
    static {
        Arrays.fill(PLAIN, 32, 128, true);
        PLAIN['"'] = PLAIN['\\'] = PLAIN['<'] = PLAIN['>'] = PLAIN['&'] = false;
    }

    final DynamicJson config;
    // Bytes available to the current buffer, excluding chunks already sent.
    int byteLimit;
    byte[] output;
    int size;

    Utf8Output(DynamicJson config) {
        this.config = config;
        byteLimit = config.maxBytes();
    }

    final void signedInteger(long value) {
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

    final void numeric(Number number) {
        if (number instanceof Integer || number instanceof Long || number instanceof Byte || number instanceof Short) {
            signedInteger(number.longValue());
            return;
        }
        Class<?> type = number.getClass();
        int max = Math.min(config.maxNumberChars(), byteLimit - size);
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
        } else if (number instanceof Double d && Double.isFinite(d)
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

    final void quoted(String text) {
        int n = text.length();
        int max = config.limits().maxStringLength();
        if (n > max && (n > 2L * max || text.codePointCount(0, n) > max)) {
            throw new IllegalArgumentException("String too long");
        }
        put('"');
        int i = 0;
        while (i < n) {
            // UTF-8 needs at least one byte per remaining UTF-16 code unit.
            int end = i + reserveRun(n - i);
            byte[] bytes = output;
            int pos = size;
            while (i < end) {
                char c = text.charAt(i);
                if (c >= 128 || !PLAIN[c]) break;
                bytes[pos++] = (byte) c;
                i++;
            }
            size = pos;
            if (i == end) continue;
            int cp = text.codePointAt(i);
            special(cp);
            i += Character.charCount(cp);
        }
        put('"');
    }

    private void special(int cp) {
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

    final void ascii(String value) {
        int i = 0;
        while (i < value.length()) {
            int end = i + reserveRun(value.length() - i);
            while (i < end) output[size++] = (byte) value.charAt(i++);
        }
    }

    final void put(int b) {
        if (size >= byteLimit) throw new IllegalArgumentException("Maximum document length exceeded");
        if (size == output.length) reserve(1);
        output[size++] = (byte) b;
    }

    final void reserve(int n) {
        if (n > byteLimit - size) throw new IllegalArgumentException("Maximum document length exceeded");
        int required = size + n;
        if (required > output.length) grow(required);
    }

    // Strings and number tokens can span several chunks. Fixed-width writes stay contiguous.
    int reserveRun(int length) {
        reserve(length);
        return length;
    }

    void grow(int required) {
        long capacity = Math.max(required, 2L * output.length);
        output = Arrays.copyOf(output, (int) Math.min(capacity, byteLimit));
    }
}
