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

import java.io.Serial;

/** A JSON syntax or contract failure with its zero-based UTF-8 byte offset. */
public final class JsonReadException extends IllegalArgumentException {
    @Serial
    private static final long serialVersionUID = 5715992594638811658L;

    /** Stable failure categories for programmatic handling. */
    public enum Code {
        SYNTAX, TYPE, DEPTH, REQUIRED, ADDITIONAL_PROPERTY, DUPLICATE,
        MIN_LENGTH, MAX_LENGTH, MIN_ITEMS, MAX_ITEMS, MINIMUM, MAXIMUM,
        EXCLUSIVE_MINIMUM, EXCLUSIVE_MAXIMUM, INTEGER_RANGE, DECIMAL_RANGE, ENUM, CONST
    }

    private final int byteOffset;
    private final Code code;
    private final String pointer;
    private final int line;
    private final int column;
    private final String expectedType;
    private final String actualType;

    JsonReadException(String message, Code code, byte[] source, int offset,
            String member, String expectedType, String actualType) {
        super(message + " at byte " + offset);
        this.byteOffset = offset;
        this.code = code;
        var location = new JsonLocation(source, offset);
        pointer = location.pointer(source, code == Code.REQUIRED || code == Code.MIN_ITEMS, member);
        line = location.line();
        column = location.column();
        this.expectedType = expectedType;
        this.actualType = actualType;
    }

    /** Returns the zero-based UTF-8 byte offset. */
    public int getByteOffset() {
        return byteOffset;
    }

    /** Returns the failure category, or null for a legacy serialized exception. */
    public Code getCode() {
        return code;
    }

    /** Returns the JSON Pointer, with an empty string at the root. */
    public String getPointer() {
        return pointer;
    }

    /** Returns the one-based line number. */
    public int getLine() {
        return line;
    }

    /** Returns the one-based column in Unicode code points. */
    public int getColumn() {
        return column;
    }

    /** Returns the contract type for a type mismatch, otherwise null. */
    public String getExpectedType() {
        return expectedType;
    }

    /** Returns the input type for a type mismatch, otherwise null. */
    public String getActualType() {
        return actualType;
    }
}
