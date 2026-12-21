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
import de.grobmeier.jjson.annotation.JsonName;
import java.math.BigDecimal;

@GenerateJsonReader
public record Scalars(@JsonName("réf/~") long id, Long count, Boolean optionalFlag, boolean active, BigDecimal price) {
    static final IllegalArgumentException FAILURE = new IllegalArgumentException("Invalid count");

    public Scalars {
        if (count < 0) {
            throw FAILURE;
        }
    }

    public Scalars(Long id, Long count, Boolean optionalFlag, Boolean active, BigDecimal price) {
        this(id.longValue(), count, optionalFlag, active.booleanValue(), price);
        throw new AssertionError("Expected the canonical constructor");
    }
}
