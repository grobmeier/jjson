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

import benchmark.generated.ComponentSchemaReader;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;
import org.openjdk.jmh.annotations.Benchmark;
import org.openjdk.jmh.annotations.BenchmarkMode;
import org.openjdk.jmh.annotations.Mode;
import org.openjdk.jmh.annotations.OutputTimeUnit;
import org.openjdk.jmh.annotations.Scope;
import org.openjdk.jmh.annotations.Setup;
import org.openjdk.jmh.annotations.State;

/** Read the same component into an application record or a schema-generated record. */
@State(Scope.Thread)
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.NANOSECONDS)
public class RecordReaders {
    private byte[] input;

    @Setup
    public void prepare() {
        input = """
                {"type":"library","version":"1.0","licenses":[{"license":{"id":"Apache-2.0"}}],\
                "name":"demo","bom-ref":"pkg:maven/example/demo@1.0"}""".getBytes(StandardCharsets.UTF_8);
        var expected = new Component("pkg:maven/example/demo@1.0", "demo", "1.0");
        var schema = ComponentSchemaReader.read(input);
        if (!expected.equals(ComponentReader.read(input))
                || !expected.equals(new Component(schema.reference(), schema.name(), schema.version()))) {
            throw new IllegalStateException("Unexpected component projection");
        }
    }

    @Benchmark
    public Component record() {
        return ComponentReader.read(input);
    }

    @Benchmark
    public ComponentSchemaReader.Component schema() {
        return ComponentSchemaReader.read(input);
    }
}
