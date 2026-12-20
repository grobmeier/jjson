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

import benchmark.generated.ComponentArrayReader;
import benchmark.generated.ComponentArrayReader.Component;
import com.fasterxml.jackson.core.JsonFactory;
import com.fasterxml.jackson.core.JsonToken;
import de.grobmeier.jjson.stream.JsonArraySession;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.concurrent.TimeUnit;
import org.openjdk.jmh.annotations.Benchmark;
import org.openjdk.jmh.annotations.BenchmarkMode;
import org.openjdk.jmh.annotations.Mode;
import org.openjdk.jmh.annotations.OutputTimeUnit;
import org.openjdk.jmh.annotations.Scope;
import org.openjdk.jmh.annotations.Setup;
import org.openjdk.jmh.annotations.State;
import org.openjdk.jmh.infra.Blackhole;

/** Stream the original top-level component records from the verified CycloneDX corpus. */
@State(Scope.Thread)
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.MICROSECONDS)
public class ComponentArrays {
    private final Jackson3Input jackson = new Jackson3Input();
    private final DslInput dsl = new DslInput();
    private final JsonArraySession<Component> session = ComponentArrayReader.newSession();
    private byte[] bytes;

    @Setup
    public void prepare() throws Exception {
        var factory = new JsonFactory();
        var out = new ByteArrayOutputStream();
        out.write('[');
        int count = 0;
        for (var fixture : Readers.documents("corpus")) {
            byte[] document = fixture.bytes();
            try (var parser = factory.createParser(document)) {
                if (parser.nextToken() != JsonToken.START_OBJECT) {
                    throw new IOException("Expected a CycloneDX object");
                }
                while (parser.nextToken() == JsonToken.FIELD_NAME) {
                    String name = parser.currentName();
                    if (parser.nextToken() != JsonToken.START_ARRAY || !"components".equals(name)) {
                        parser.skipChildren();
                        continue;
                    }
                    while (parser.nextToken() == JsonToken.START_OBJECT) {
                        int start = Math.toIntExact(parser.currentTokenLocation().getByteOffset());
                        parser.skipChildren();
                        int end = Math.toIntExact(parser.currentTokenLocation().getByteOffset()) + 1;
                        if (count++ != 0) {
                            out.write(',');
                        }
                        out.write(document, start, end - start);
                    }
                    if (parser.currentToken() != JsonToken.END_ARRAY) {
                        throw new IOException("Expected component objects");
                    }
                }
            }
        }
        out.write(']');
        bytes = out.toByteArray();
        var expected = ComponentArrayReader.read(bytes);
        if (count != 162 || expected.size() != count) {
            throw new IllegalStateException("Unexpected component count");
        }
        var actual = new ArrayList<Component>();
        ComponentArrayReader.forEach(input(), actual::add);
        if (!expected.equals(actual)) {
            throw new IllegalStateException("Generated component stream mismatch");
        }
        actual.clear();
        session.forEach(input(), actual::add);
        if (!expected.equals(actual)) {
            throw new IllegalStateException("Component session mismatch");
        }
        for (var reader : new CycloneDxInput[] {jackson, dsl}) {
            actual.clear();
            reader.streamComponents(input(), actual::add);
            if (!expected.equals(actual)) {
                throw new IllegalStateException("Component mismatch for " + reader.getClass().getSimpleName());
            }
        }
    }

    private ByteArrayInputStream input() {
        return new ByteArrayInputStream(bytes);
    }

    @Benchmark
    public void jjson(Blackhole results) throws IOException {
        ComponentArrayReader.forEach(input(), results::consume);
    }

    @Benchmark
    public void session(Blackhole results) throws IOException {
        session.forEach(input(), results::consume);
    }

    @Benchmark
    public void jackson3(Blackhole results) throws IOException {
        jackson.streamComponents(input(), results::consume);
    }

    @Benchmark
    public void dslJson(Blackhole results) throws IOException {
        dsl.streamComponents(input(), results::consume);
    }

    public static void main(String[] args) throws Exception {
        var benchmark = new ComponentArrays();
        benchmark.prepare();
        System.out.printf("Matched 162 streamed components (%d bytes)%n", benchmark.bytes.length);
    }
}
