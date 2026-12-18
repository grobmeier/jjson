/*
 *  Copyright 2007 Christian Grobmeier 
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
package de.grobmeier.jjson.convert;

import de.grobmeier.jjson.JSONArray;
import de.grobmeier.jjson.JSONBoolean;
import de.grobmeier.jjson.JSONDepthLimitException;
import de.grobmeier.jjson.JSONNull;
import de.grobmeier.jjson.JSONNumber;
import de.grobmeier.jjson.JSONObject;
import de.grobmeier.jjson.JSONString;
import de.grobmeier.jjson.JSONValue;

/** Reads JSON values with the legacy scalar and trailing comma extensions. */
public class JSONDecoder {
    static final int DEFAULT_MAX_DEPTH = 128;

    private final String source;
    private final int maxDepth;
    private int position;

    /**
     * Creates a decoder with a maximum nesting depth of 128.
     * @param json the JSON string
     */
    public JSONDecoder(final String json) {
        this(json, DEFAULT_MAX_DEPTH);
    }

    /**
     * Creates a decoder with the specified maximum nesting depth.
     * A root object or array has depth one. Scalar values do not increase depth.
     * @param json the JSON string
     * @param maxDepth the maximum number of containers along one path
     * @throws IllegalArgumentException if the limit is less than one
     */
    public JSONDecoder(final String json, final int maxDepth) {
        this.maxDepth = validateMaxDepth(maxDepth);
        source = java.util.Objects.requireNonNull(json, "json");
    }

    static int validateMaxDepth(int maxDepth) {
        if (maxDepth < 1) {
            throw new IllegalArgumentException("Maximum JSON nesting depth must be at least one");
        }
        return maxDepth;
    }

    /**
     * Reads one complete JSON document.
     * @return the decoded value
     * @throws JSONDepthLimitException if an object or array exceeds the nesting limit
     * @throws IllegalArgumentException if the input cannot be decoded
     */
    public JSONValue decode() {
        position = 0;
        JSONValue result = readValue(0);
        whitespace();
        if (position != source.length()) {
            throw error("Unexpected data after JSON value");
        }
        return result;
    }

    private JSONValue readValue(int depth) {
        whitespace();
        int ch = peek();
        if (ch == '{' || ch == '[') {
            if (depth >= maxDepth) {
                throw new JSONDepthLimitException(maxDepth);
            }
            position++;
            return ch == '{' ? readObject(depth + 1) : readArray(depth + 1);
        }
        switch (ch) {
            case '"': return new JSONString(readString());
            case 't': case 'T': literal("true"); return new JSONBoolean(true);
            case 'f': case 'F': literal("false"); return new JSONBoolean(false);
            case 'n': case 'N': literal("null"); return new JSONNull();
            default: return readNumber();
        }
    }

    private JSONObject readObject(int depth) {
        JSONObject result = new JSONObject();
        whitespace();
        while (!take('}')) {
            String key = readString();
            whitespace();
            expect(':');
            result.put(key, readValue(depth));
            whitespace();
            if (take('}')) {
                break;
            }
            expect(',');
            whitespace();
        }
        return result;
    }

    private JSONArray readArray(int depth) {
        JSONArray result = new JSONArray();
        whitespace();
        while (!take(']')) {
            result.add(readValue(depth));
            whitespace();
            if (take(']')) {
                break;
            }
            expect(',');
            whitespace();
        }
        return result;
    }

    private JSONNumber readNumber() {
        // Preserve the original precision, scale and exponent. Keep legacy +1 and .5 input.
        boolean positive = take('+');
        int start = position;
        boolean negative = !positive && take('-');
        boolean leadingPoint = peek() == '.';
        if (!leadingPoint && !take('0')) {
            digits();
        }
        if (take('.')) {
            digits();
        }
        if (take('e') || take('E')) {
            if (!take('+')) {
                take('-');
            }
            digits();
        }
        String text = source.substring(start, position);
        if (leadingPoint) {
            text = negative ? "-0" + text.substring(1) : "0" + text;
        }
        return new JSONNumber(text);
    }

    private void digits() {
        int start = position;
        while (peek() >= '0' && peek() <= '9') {
            position++;
        }
        if (start == position) {
            throw error("Expected a digit");
        }
    }

    private String readString() {
        expect('"');
        StringBuilder result = new StringBuilder();
        while (position < source.length()) {
            char ch = source.charAt(position++);
            if (ch == '"') {
                return result.toString();
            }
            if (ch < 0x20) {
                throw error("Unescaped control character");
            }
            result.append(ch == '\\' ? decodeEscape() : ch);
        }
        throw error("Unterminated JSON string");
    }

    private char decodeEscape() {
        if (peek() == -1) {
            throw error("Incomplete JSON escape");
        }
        switch (source.charAt(position++)) {
            case '"': return '"';
            case '\\': return '\\';
            case '/': return '/';
            case 'b': return '\b';
            case 'f': return '\f';
            case 'n': return '\n';
            case 'r': return '\r';
            case 't': return '\t';
            case 'u':
                int value = 0;
                for (int i = 0; i < 4; i++) {
                    int digit = peek() > 127 ? -1 : Character.digit(peek(), 16);
                    if (digit < 0) {
                        throw error("Invalid Unicode escape");
                    }
                    position++;
                    value = value * 16 + digit;
                }
                return (char) value;
            default: throw error("Invalid JSON escape");
        }
    }

    private void literal(String word) {
        if (!source.regionMatches(true, position, word, 0, word.length())) {
            throw error("Expected " + word);
        }
        position += word.length();
    }

    private void whitespace() {
        while (true) {
            switch (peek()) {
                case ' ': case '\t': case '\r': case '\n': position++; break;
                default: return;
            }
        }
    }

    private int peek() {
        return position < source.length() ? source.charAt(position) : -1;
    }

    private boolean take(char ch) {
        if (peek() != ch) {
            return false;
        }
        position++;
        return true;
    }

    private void expect(char ch) {
        if (!take(ch)) {
            throw error("Expected " + ch);
        }
    }

    private IllegalArgumentException error(String message) {
        return new IllegalArgumentException(message + " at character " + position);
    }
}
