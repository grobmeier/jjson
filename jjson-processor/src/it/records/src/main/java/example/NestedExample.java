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

import java.util.List;

import static java.nio.charset.StandardCharsets.UTF_8;

public class NestedExample {
    public static void main(String[] args) {
        byte[] utf8 = """
                {"components":[{"tags":["api","api"],"bom-ref":"c1"},{"bom-ref":"c2","tags":[]}],
                 "metadata":{"timestamp":"2026-12-21T10:00:00Z"}}
                """.getBytes(UTF_8);
        var expected = new Bom(new Bom.Metadata("2026-12-21T10:00:00Z"), List.of(
                new Bom.Component("c1", List.of("api", "api")), new Bom.Component("c2", List.of())));
        var result = BomReader.read(utf8);
        if (!expected.equals(result)) {
            throw new AssertionError(result);
        }
        immutable(result.components());
        result.components().forEach(component -> immutable(component.tags()));
        System.out.println(result);
    }

    private static void immutable(List<?> list) {
        try {
            list.clear();
            throw new AssertionError("Expected an immutable list");
        } catch (UnsupportedOperationException expected) {
            // The caller cannot change the contents.
        }
    }
}
