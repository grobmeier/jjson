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
package example;

import static java.nio.charset.StandardCharsets.UTF_8;

public class UpdateExample {
    public static void main(String[] args) {
        String start = "{\"bom-ref\":\"c1\",\"description\":null";
        var missing = ComponentUpdateReader.read((start + "}").getBytes(UTF_8));
        var cleared = ComponentUpdateReader.read((start + ",\"tags\":null}").getBytes(UTF_8));
        var empty = ComponentUpdateReader.read((start + ",\"tags\":[]}").getBytes(UTF_8));
        if (missing.version() != null || missing.description() != null || missing.tags().isPresent()
                || missing.tags().isNull() || missing.tags().value() != null
                || !cleared.tags().isPresent() || !cleared.tags().isNull() || cleared.tags().value() != null
                || !empty.tags().isPresent() || empty.tags().isNull() || !empty.tags().value().isEmpty()) {
            throw new AssertionError("Expected distinct missing, null and empty list states");
        }
        try {
            empty.tags().value().add("item");
            throw new AssertionError("Expected an immutable list");
        } catch (UnsupportedOperationException expected) {
            System.out.println("Missing, null and empty lists passed.");
        }
    }
}
