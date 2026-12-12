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

    private final int byteOffset;

    JsonReadException(String message, int byteOffset) {
        super(message + " at byte " + byteOffset);
        this.byteOffset = byteOffset;
    }

    /** Returns the cursor position at the point of failure. */
    public int getByteOffset() {
        return byteOffset;
    }
}
