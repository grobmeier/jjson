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
    final DynamicJson config;
    byte[] output;
    int size;

    Utf8Output(DynamicJson config) {
        this.config = config;
    }

    final void numeric(Number number) {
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

    final void quoted(String text) {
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

    final void ascii(String value) {
        int length = value.length();
        reserve(length);
        for (int i = 0; i < length; i++) output[size++] = (byte) value.charAt(i);
    }

    final void put(int b) {
        if (size >= config.maxBytes()) throw new IllegalArgumentException("Maximum document length exceeded");
        if (size == output.length) reserve(1);
        output[size++] = (byte) b;
    }

    final void reserve(int n) {
        if (n > config.maxBytes() - size) throw new IllegalArgumentException("Maximum document length exceeded");
        int required = size + n;
        if (required > output.length) {
            long capacity = Math.max(required, 2L * output.length);
            output = Arrays.copyOf(output, (int) Math.min(capacity, config.maxBytes()));
        }
    }
}
