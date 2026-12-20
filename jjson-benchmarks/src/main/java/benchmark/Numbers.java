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

import de.grobmeier.jjson.stream.JsonCursor;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.StringJoiner;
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

/** Isolate decimal conversion and skipped-number validation from object and stream handling. */
@State(Scope.Thread)
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.MICROSECONDS)
public class Numbers {
    private static final int COUNT = 1000;

    public enum Workload {
        SHORT("0", "-1", "9.99", "-0.000", "123456.7800"),
        EXPONENT("1.20E+5", "-3.14159265e-8", "0e+04", "99999999999999999.9", "0.000000000000000123400"),
        LONG("9223372036854775808", "-1234567890123456789.0123400e-12", "9".repeat(38), "1." + "2".repeat(39));

        private final String[] tokens;

        Workload(String... tokens) {
            this.tokens = tokens;
        }

        String token(int index) {
            return tokens[index % tokens.length];
        }
    }

    @Param
    public Workload workload;
    private byte[] bytes;

    @Setup
    public void prepare() {
        var input = new StringJoiner(",", "[", "]");
        for (int i = 0; i < COUNT; i++) {
            input.add(workload.token(i));
        }
        bytes = input.toString().getBytes(StandardCharsets.UTF_8);
        var cursor = new Cursor(bytes);
        for (int i = 0; i < COUNT; i++) {
            if (!new BigDecimal(workload.token(i)).equals(cursor.decimal(i))) {
                throw new IllegalStateException("Decimal mismatch at index " + i);
            }
        }
        cursor.done();
        skip();
    }

    @Benchmark
    public void read(Blackhole results) {
        var cursor = new Cursor(bytes);
        for (int i = 0; i < COUNT; i++) {
            results.consume(cursor.decimal(i));
        }
        cursor.done();
    }

    @Benchmark
    public void skip() {
        var cursor = new Cursor(bytes);
        for (int i = 0; i < COUNT; i++) {
            cursor.skip(i);
        }
        cursor.done();
    }

    private static final class Cursor extends JsonCursor {
        Cursor(byte[] bytes) {
            super(bytes);
        }

        BigDecimal decimal(int index) {
            expect(index == 0 ? '[' : ',');
            return readDecimal();
        }

        void skip(int index) {
            expect(index == 0 ? '[' : ',');
            skipValue(1);
        }

        void done() {
            expect(']');
            finish();
        }
    }

    public static void main(String[] args) {
        for (Workload workload : Workload.values()) {
            var trial = new Numbers();
            trial.workload = workload;
            trial.prepare();
            System.out.println(workload + " checked " + COUNT + " decimal values and skipped tokens");
        }
    }
}
