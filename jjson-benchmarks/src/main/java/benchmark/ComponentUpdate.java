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
package benchmark;

import de.grobmeier.jjson.annotation.GenerateJsonReader;
import de.grobmeier.jjson.annotation.JsonName;
import de.grobmeier.jjson.annotation.JsonNullable;
import de.grobmeier.jjson.annotation.JsonOptional;
import de.grobmeier.jjson.stream.JsonField;
import java.util.List;

@GenerateJsonReader
public record ComponentUpdate(
        @JsonName("bom-ref") String reference,
        @JsonOptional String version,
        @JsonNullable String description,
        @JsonOptional @JsonNullable JsonField<List<String>> tags) {}
