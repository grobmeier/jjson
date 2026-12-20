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

import benchmark.generated.CdxReader;
import benchmark.generated.GraphReader;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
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
import org.openjdk.jmh.infra.Blackhole;

/** Compares typed projections of preloaded, checksum-verified CycloneDX bytes. */
@State(Scope.Thread)
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.MICROSECONDS)
public class Readers {
    @Param({"verifier", "corpus"})
    public String workload;

    private final Jackson3Input jackson3 = new Jackson3Input();
    private final DslInput dsl = new DslInput();
    private final List<byte[]> files = new ArrayList<>();

    record Fixture(Path path, byte[] bytes) {}

    static List<Fixture> documents(String workload) throws Exception {
        var documents = new ArrayList<Fixture>();
        Path repository = Path.of(System.getenv().getOrDefault("JJSON_FIXTURES",
                Path.of(System.getProperty("user.home"), ".m2", "repository").toString()));
        MessageDigest sha256 = MessageDigest.getInstance("SHA-256");
        for (String line : Files.readAllLines(Path.of("fixtures.sha256"))) {
            if (line.isBlank() || line.startsWith("#")) {
                continue;
            }
            String[] entry = line.split("  ", 2);
            if ("verifier".equals(workload) && !entry[1].endsWith("/sbom-verifier-maven-plugin-0.3.1-cyclonedx.json")) {
                continue;
            }
            Path path = repository.resolve(entry[1]);
            if (!Files.isRegularFile(path)) {
                path = Path.of("target", "fixtures", entry[1]);
            }
            if (!Files.isRegularFile(path)) {
                throw new IOException("Missing " + entry[1] + ". Run bash jjson-benchmarks/fetch-fixtures.sh");
            }
            byte[] bytes = Files.readAllBytes(path);
            if (!HexFormat.of().formatHex(sha256.digest(bytes)).equals(entry[0])) {
                throw new IOException("Wrong SHA-256 for " + path);
            }
            documents.add(new Fixture(path, bytes));
        }
        return documents;
    }

    @Setup
    public void load() throws Exception {
        int components = 0;
        int dependencies = 0;
        int edges = 0;
        for (var fixture : documents(workload)) {
            byte[] bytes = fixture.bytes();
            var identities = CdxReader.read(bytes);
            if (!identities.equals(JacksonProjection.read(bytes))
                    || !identities.equals(jackson3.identities(bytes)) || !identities.equals(dsl.identities(bytes))) {
                throw new IllegalStateException("Component identities differ in " + fixture.path());
            }
            var graph = GraphReader.read(bytes);
            if (!graph.equals(JacksonGraph.read(bytes))
                    || !graph.equals(jackson3.graph(bytes)) || !graph.equals(dsl.graph(bytes))) {
                throw new IllegalStateException("Dependency graphs differ in " + fixture.path());
            }
            components += graph.components() == null ? 0 : graph.components().size();
            dependencies += graph.dependencies().size();
            for (var dependency : graph.dependencies()) {
                edges += dependency.dependsOn().size();
            }
            files.add(bytes);
        }
        if ("corpus".equals(workload) && (components != 162 || dependencies != 183 || edges != 308)) {
            throw new IllegalStateException("Unexpected corpus graph totals");
        }
        if (files.size() != ("verifier".equals(workload) ? 1 : 21)) {
            throw new IllegalStateException("Unexpected file count for " + workload);
        }
    }

    @Benchmark
    public void jjson(Blackhole results) {
        for (byte[] bytes : files) {
            results.consume(CdxReader.read(bytes));
        }
    }

    @Benchmark
    public void jackson(Blackhole results) throws IOException {
        for (byte[] bytes : files) {
            results.consume(JacksonProjection.read(bytes));
        }
    }

    @Benchmark
    public void graphJjson(Blackhole results) {
        for (byte[] bytes : files) {
            results.consume(GraphReader.read(bytes));
        }
    }

    @Benchmark
    public void graphJackson(Blackhole results) throws IOException {
        for (byte[] bytes : files) {
            results.consume(JacksonGraph.read(bytes));
        }
    }

    @Benchmark
    public void jackson3(Blackhole results) throws IOException {
        for (byte[] bytes : files) {
            results.consume(jackson3.identities(bytes));
        }
    }

    @Benchmark
    public void dslJson(Blackhole results) throws IOException {
        for (byte[] bytes : files) {
            results.consume(dsl.identities(bytes));
        }
    }

    @Benchmark
    public void graphJackson3(Blackhole results) throws IOException {
        for (byte[] bytes : files) {
            results.consume(jackson3.graph(bytes));
        }
    }

    @Benchmark
    public void graphDslJson(Blackhole results) throws IOException {
        for (byte[] bytes : files) {
            results.consume(dsl.graph(bytes));
        }
    }

    public static void main(String[] args) throws Exception {
        for (String workload : List.of("verifier", "corpus")) {
            Readers readers = new Readers();
            readers.workload = workload;
            readers.load();
            System.out.printf("%s matched on %d files%n", workload, readers.files.size());
        }
    }
}
