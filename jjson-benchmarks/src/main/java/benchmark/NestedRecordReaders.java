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

import benchmark.generated.BomSchemaReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.StringJoiner;
import java.util.concurrent.TimeUnit;
import org.openjdk.jmh.annotations.Benchmark;
import org.openjdk.jmh.annotations.BenchmarkMode;
import org.openjdk.jmh.annotations.Mode;
import org.openjdk.jmh.annotations.OutputTimeUnit;
import org.openjdk.jmh.annotations.Scope;
import org.openjdk.jmh.annotations.Setup;
import org.openjdk.jmh.annotations.State;

/** Compare application and schema records on one preloaded synthetic document. */
@State(Scope.Thread)
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.MICROSECONDS)
public class NestedRecordReaders {
    private byte[] input;

    @Setup
    public void prepare() {
        var items = new StringJoiner(",", "[", "]");
        var expected = new ArrayList<Bom.Component>();
        for (int i = 0; i < 64; i++) {
            String reference = "pkg:maven/example/demo" + i + "@1.0";
            String tags = i % 4 == 0 ? "[]" : "[\"api\",\"café\"]";
            items.add("""
                    {"type":"library","tags":%s,"bom-ref":"%s","licenses":[{"id":"Apache-2.0"}]}"""
                    .formatted(tags, reference));
            expected.add(new Bom.Component(reference, i % 4 == 0 ? List.of() : List.of("api", "café")));
        }
        String timestamp = "2026-12-21T10:00:00Z";
        input = """
                {"components":%s,"metadata":{"timestamp":"%s"}}"""
                .formatted(items, timestamp).getBytes(StandardCharsets.UTF_8);
        var document = new Bom(new Bom.Metadata(timestamp), expected);
        var schema = BomSchemaReader.read(input);
        var projected = new Bom(new Bom.Metadata(schema.metadata().timestamp()), schema.components().stream()
                .map(item -> new Bom.Component(item.reference(), item.tags())).toList());
        if (!document.equals(BomReader.read(input)) || !document.equals(projected)) {
            throw new IllegalStateException("Unexpected nested component projection");
        }
    }

    @Benchmark
    public Bom record() {
        return BomReader.read(input);
    }

    @Benchmark
    public BomSchemaReader.Bom schema() {
        return BomSchemaReader.read(input);
    }
}
