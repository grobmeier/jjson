/*
 * Copyright 2026 Christian Grobmeier
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package example;

import de.grobmeier.jjson.JSONNumber;
import de.grobmeier.jjson.stream.JsonReadException;
import java.nio.charset.StandardCharsets;
import java.util.List;

public final class PreviousConsumer {
    public static void main(String[] args) {
        String input = "[0," + new JSONNumber("5").toJSON() + ",10]";
        if (!ScoresReader.read(input.getBytes(StandardCharsets.UTF_8)).equals(List.of(0L, 5L, 10L))) {
            throw new AssertionError("Unexpected scores");
        }
        try {
            ScoresReader.read("[5,2]".getBytes(StandardCharsets.UTF_8));
            throw new AssertionError("Expected an enum error");
        } catch (JsonReadException e) {
            if (e.getCode() != JsonReadException.Code.ENUM || !"/1".equals(e.getPointer()) || e.getByteOffset() != 3) {
                throw e;
            }
        }
    }
}
