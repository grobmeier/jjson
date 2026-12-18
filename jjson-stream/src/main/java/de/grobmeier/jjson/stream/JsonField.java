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

/**
 * A property whose presence matters independently of its value.
 *
 * @param <T> the declared Java value type
 * @param isPresent true if the input object contained the property, even if its value was null
 * @param value the decoded value, or null for a missing property or an explicit JSON null
 */
public record JsonField<T>(boolean isPresent, T value) {
    /** A missing property cannot carry a value. */
    public JsonField {
        if (!isPresent && value != null) {
            throw new IllegalArgumentException("A missing property cannot have a value");
        }
    }

    /** Returns true only for an explicit JSON null. */
    public boolean isNull() {
        return isPresent && value == null;
    }
}
