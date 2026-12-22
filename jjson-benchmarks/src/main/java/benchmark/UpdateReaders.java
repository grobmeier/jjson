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

import benchmark.generated.UpdateSchemaReader;
import de.grobmeier.jjson.stream.JsonField;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.openjdk.jmh.annotations.Benchmark;
import org.openjdk.jmh.annotations.BenchmarkMode;
import org.openjdk.jmh.annotations.Mode;
import org.openjdk.jmh.annotations.OutputTimeUnit;
import org.openjdk.jmh.annotations.Param;
import org.openjdk.jmh.annotations.Scope;
import org.openjdk.jmh.annotations.Setup;
import org.openjdk.jmh.annotations.State;

/** Compare the same update with each input state of a tracked list. */
@State(Scope.Thread)
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.NANOSECONDS)
public class UpdateReaders {
    @Param({"omitted", "null", "empty", "populated"})
    public String tags;

    private byte[] input;

    @Setup
    public void prepare() {
        String suffix = switch (tags) {
            case "omitted" -> "";
            case "null" -> ",\"tags\":null";
            case "empty" -> ",\"tags\":[]";
            case "populated" -> ",\"tags\":[\"api\",\"test\"]";
            default -> throw new IllegalArgumentException(tags);
        };
        input = ("{\"bom-ref\":\"c1\",\"description\":null" + suffix + "}").getBytes(StandardCharsets.UTF_8);
        List<String> values = switch (tags) {
            case "populated" -> List.of("api", "test");
            case "empty" -> List.of();
            default -> null;
        };
        var expected = new ComponentUpdate("c1", null, null, new JsonField<>(!tags.equals("omitted"), values));
        var schema = UpdateSchemaReader.read(input);
        var projected = new ComponentUpdate(schema.reference(), schema.version(), schema.description(), schema.tags());
        if (!expected.equals(projected) || !expected.equals(ComponentUpdateReader.read(input))) {
            throw new IllegalStateException("Unexpected update for " + tags);
        }
    }

    @Benchmark
    public ComponentUpdate record() {
        return ComponentUpdateReader.read(input);
    }

    @Benchmark
    public UpdateSchemaReader.ComponentUpdate schema() {
        return UpdateSchemaReader.read(input);
    }
}
