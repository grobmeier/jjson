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
package de.grobmeier.jjson.internal;

/** Shared quoting for Java text in the object model and annotation mapper. */
public final class JsonStrings {
    private static final String HEX_DIGITS = "0123456789ABCDEF";

    private JsonStrings() {}

    public static void appendQuoted(StringBuilder result, String string, boolean asciiOnly) {
        result.append('"');
        for (int i = 0; i < string.length(); i++) {
            char value = string.charAt(i);
            switch (value) {
                case '"':
                    result.append("\\\"");
                    break;
                case '\\':
                    result.append("\\\\");
                    break;
                case '\b':
                    result.append("\\b");
                    break;
                case '\f':
                    result.append("\\f");
                    break;
                case '\n':
                    result.append("\\n");
                    break;
                case '\r':
                    result.append("\\r");
                    break;
                case '\t':
                    result.append("\\t");
                    break;
                default:
                    // Keep the historical escape format, including one escape per UTF-16 code unit.
                    if (value < 0x20 || (asciiOnly && value > 0x7f) || Character.isSurrogate(value)) {
                        result.append("\\u");
                        result.append(HEX_DIGITS.charAt(value >>> 12));
                        result.append(HEX_DIGITS.charAt((value >>> 8) & 0xf));
                        result.append(HEX_DIGITS.charAt((value >>> 4) & 0xf));
                        result.append(HEX_DIGITS.charAt(value & 0xf));
                    } else {
                        result.append(value);
                    }
            }
        }
        result.append('"');
    }
}
