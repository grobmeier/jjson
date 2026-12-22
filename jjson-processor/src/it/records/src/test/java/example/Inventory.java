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

import de.grobmeier.jjson.annotation.GenerateJsonReader;
import example.nested.Part;
import java.util.List;

@GenerateJsonReader
public record Inventory(Part first, List<Part> parts, List<Long> ids,
        example.nested.Component local, Group.Component other) {
    public record Group() {
        public record Component(boolean active) {}
    }
}
