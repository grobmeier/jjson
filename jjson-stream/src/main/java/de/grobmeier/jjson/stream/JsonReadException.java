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
        EXCLUSIVE_MINIMUM, EXCLUSIVE_MAXIMUM, INTEGER_RANGE, DECIMAL_RANGE, ENUM, CONST,
        MAX_ITEM_BYTES
    }

    // Retain the original int fields for exceptions serialized by previous releases.
    private final long offset64;
    private final long line64;
    private final long column64;
    private final String detail;
    private final int byteOffset;
    private final Code code;
    private final String pointer;
    private final int line;
    private final int column;
    private final String expectedType;
    private final String actualType;

    JsonReadException(String message, Code code, byte[] source, int offset,
            String member, String expectedType, String actualType) {
        this(message, code, source, offset, member, expectedType, actualType, new JsonLocation(source, offset));
    }

    private JsonReadException(String message, Code code, byte[] source, int offset,
            String member, String expectedType, String actualType, JsonLocation location) {
        this(message, code, offset, location.line(), location.column(),
                location.pointer(source, code == Code.REQUIRED || code == Code.MIN_ITEMS, member),
                expectedType, actualType);
    }

    JsonReadException(String message, Code code, long offset, long line, long column,
            String pointer, String expectedType, String actualType) {
        super(message + " at byte " + offset);
        this.detail = message;
        this.code = code;
        this.pointer = pointer;
        this.expectedType = expectedType;
        this.actualType = actualType;
        this.byteOffset = offset <= Integer.MAX_VALUE ? (int) offset : -1;
        this.line = line <= Integer.MAX_VALUE ? (int) line : -1;
        this.column = column <= Integer.MAX_VALUE ? (int) column : -1;
        this.offset64 = offset;
        this.line64 = line;
        this.column64 = column;
    }

    JsonReadException inArray(int index, long start, long startLine, long startColumn) {
        return new JsonReadException(detail, code, start + byteOffset, startLine + line - 1,
                line == 1 ? startColumn + column - 1 : column, "/" + index + pointer, expectedType, actualType);
    }

    /** Returns the zero-based byte offset, or throws ArithmeticException if it exceeds int range. */
    public int getByteOffset() {
        return Math.toIntExact(getByteOffsetLong());
    }

    /** Returns the zero-based UTF-8 byte offset, including for large streams. */
    public long getByteOffsetLong() {
        return byteOffset < 0 ? offset64 : byteOffset;
    }

    /** Returns the failure category, or null for a legacy serialized exception. */
    public Code getCode() {
        return code;
    }

    /** Returns the JSON Pointer, with an empty string at the root. */
    public String getPointer() {
        return pointer;
    }

    /** Returns the one-based line number, or throws ArithmeticException if it exceeds int range. */
    public int getLine() {
        return Math.toIntExact(getLineLong());
    }

    /** Returns the one-based line number, including for large streams. */
    public long getLineLong() {
        return line < 0 ? line64 : line;
    }

    /** Returns the one-based column, or throws ArithmeticException if it exceeds int range. */
    public int getColumn() {
        return Math.toIntExact(getColumnLong());
    }

    /** Returns the one-based column in Unicode code points, including for large streams. */
    public long getColumnLong() {
        return column < 0 ? column64 : column;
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
