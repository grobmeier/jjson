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

public class Example {
    public static void main(String[] args) {
        byte[] utf8 = """
                {"version":"1","extra":[{"active":true}],"bom-ref":"c1","name":"lib"}
                """.getBytes(UTF_8);
        Component component = ComponentReader.read(utf8);
        if (!component.equals(new Component("c1", "lib", "1"))) {
            throw new AssertionError(component);
        }
        String text = ComponentWriter.writeString(component);
        if (!text.equals("{\"bom-ref\":\"c1\",\"name\":\"lib\",\"version\":\"1\"}")) {
            throw new AssertionError(text);
        }
        System.out.println(component);
    }
}
