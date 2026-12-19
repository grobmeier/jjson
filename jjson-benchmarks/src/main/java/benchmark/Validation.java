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

import benchmark.generated.ProductsReader;
import benchmark.generated.ValidatedProductsReader;
import de.grobmeier.jjson.stream.JsonReadException;
import java.nio.charset.StandardCharsets;
import java.util.StringJoiner;
import java.util.concurrent.TimeUnit;
import org.openjdk.jmh.annotations.Benchmark;
import org.openjdk.jmh.annotations.BenchmarkMode;
import org.openjdk.jmh.annotations.Mode;
import org.openjdk.jmh.annotations.OutputTimeUnit;
import org.openjdk.jmh.annotations.Scope;
import org.openjdk.jmh.annotations.Setup;
import org.openjdk.jmh.annotations.State;

/** Compare the same typed projection with and without additional scalar and size constraints. */
@State(Scope.Thread)
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.MICROSECONDS)
public class Validation {
    private static final int COUNT = 1000;
    private byte[] valid;
    private byte[] early;
    private byte[] late;

    @Setup
    public void prepare() {
        valid = catalogue(-1);
        var plain = ProductsReader.read(valid).products();
        var checked = ValidatedProductsReader.read(valid).products();
        if (plain.size() != COUNT || checked.size() != COUNT) {
            throw new IllegalStateException("Unexpected product count");
        }
        for (int i = 0; i < COUNT; i++) {
            var item = plain.get(i);
            var expected = new ValidatedProductsReader.Product(item.id(), item.name(), item.price(),
                    item.currency(), item.status(), item.tags());
            if (!expected.equals(checked.get(i))) {
                throw new IllegalStateException("Product projections differ at index " + i);
            }
        }
        String text = new String(valid, StandardCharsets.UTF_8);
        checkChoice(text.replaceFirst("EUR", "USD"), "currency", "USD", JsonReadException.Code.CONST);
        checkChoice(text.replaceFirst("active", "hidden"), "status", "hidden", JsonReadException.Code.ENUM);
        early = checkFailure(0);
        late = checkFailure(COUNT - 1);
    }

    private static byte[] catalogue(int invalid) {
        var products = new StringJoiner(",", "{\"products\":[", "]}");
        for (int i = 0; i < COUNT; i++) {
            String price = i == invalid ? "0.00" : "9.99";
            String status = i % 2 == 0 ? "active" : "paused";
            products.add("""
                    {"id":%d,"name":"Café %d","price":%s,"currency":"EUR","status":"%s","tags":["sale","new"]}"""
                    .formatted(i + 1, i + 1, price, status));
        }
        return products.toString().getBytes(StandardCharsets.UTF_8);
    }

    private static void checkChoice(String text, String field, String token, JsonReadException.Code code) {
        byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
        ProductsReader.read(bytes);
        var error = reject(bytes);
        int start = text.indexOf('"' + token + '"');
        int offset = text.substring(0, start).getBytes(StandardCharsets.UTF_8).length;
        if (error.getCode() != code || !("/products/0/" + field).equals(error.getPointer())
                || error.getByteOffset() != offset) {
            throw new IllegalStateException("Wrong diagnostic for " + field, error);
        }
    }

    private static byte[] checkFailure(int index) {
        byte[] bytes = catalogue(index);
        if (ProductsReader.read(bytes).products().get(index).price().signum() != 0) {
            throw new IllegalStateException("Expected zero price at index " + index);
        }
        var error = reject(bytes);
        String text = new String(bytes, StandardCharsets.UTF_8);
        int start = text.indexOf("0.00");
        int offset = text.substring(0, start).getBytes(StandardCharsets.UTF_8).length;
        if (error.getCode() != JsonReadException.Code.EXCLUSIVE_MINIMUM
                || !("/products/" + index + "/price").equals(error.getPointer())
                || offset != error.getByteOffset()) {
            throw new IllegalStateException("Wrong diagnostic for product " + index, error);
        }
        return bytes;
    }

    private static JsonReadException reject(byte[] bytes) {
        try {
            ValidatedProductsReader.read(bytes);
            throw new IllegalStateException("Invalid catalogue accepted");
        } catch (JsonReadException failure) {
            return failure;
        }
    }

    @Benchmark
    public ProductsReader.Catalogue typed() {
        return ProductsReader.read(valid);
    }

    @Benchmark
    public ValidatedProductsReader.Catalogue validated() {
        return ValidatedProductsReader.read(valid);
    }

    @Benchmark
    public JsonReadException invalidFirst() {
        return reject(early);
    }

    @Benchmark
    public JsonReadException invalidLast() {
        return reject(late);
    }

    public static void main(String[] args) {
        var trial = new Validation();
        trial.prepare();
        System.out.println("Matched " + COUNT + " products (" + trial.valid.length
                + " bytes) and verified the first and last failure locations.");
    }
}
