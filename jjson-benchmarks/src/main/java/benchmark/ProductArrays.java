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

import benchmark.generated.ProductArrayReader;
import benchmark.generated.ProductArrayReader.Product;
import com.fasterxml.jackson.core.JsonFactory;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonToken;
import de.grobmeier.jjson.stream.JsonArraySession;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.StringJoiner;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import org.openjdk.jmh.annotations.Benchmark;
import org.openjdk.jmh.annotations.BenchmarkMode;
import org.openjdk.jmh.annotations.Mode;
import org.openjdk.jmh.annotations.OutputTimeUnit;
import org.openjdk.jmh.annotations.Param;
import org.openjdk.jmh.annotations.Scope;
import org.openjdk.jmh.annotations.Setup;
import org.openjdk.jmh.annotations.State;
import org.openjdk.jmh.infra.Blackhole;

/** Compare product lists and callbacks from preloaded UTF-8 arrays. */
@State(Scope.Thread)
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.MICROSECONDS)
public class ProductArrays {
    private static final JsonFactory FACTORY = new JsonFactory();

    public enum Workload {
        SINGLE(1), ASCII(1000), UNICODE(1000), ESCAPED(1000), DECIMAL(1000), MIXED(1000),
        SHUFFLED(1000), SPACED(1000), WIDE(1000), WIDE_VARIED(1000),
        WIDE_STRINGS(1000), WIDE_UTF8(1000), WIDE_ARRAYS(1000),
        ALTERNATING(1000), IRREGULAR(1000), REPEATED(1000), REPEATED_UTF8(1000), EMPTY(1000), LARGE(100_000);

        final int count;

        Workload(int count) {
            this.count = count;
        }
    }

    @Param
    public Workload workload;

    private final DslProducts dsl = new DslProducts();
    private final JsonArraySession<Product> session = ProductArrayReader.newSession();
    private byte[] bytes;

    @Setup
    public void prepare() throws IOException {
        var input = new StringJoiner(",", "[", "]");
        var expected = new ArrayList<Product>(workload.count);
        String prefix = switch (workload) {
            case UNICODE, ESCAPED -> "Café 東京 🍎 ";
            default -> "Product ";
        };
        String[] prices = switch (workload) {
            case DECIMAL -> new String[] {"1234567890123456789.0123400e-12"};
            case MIXED -> new String[] {"9.99", "-0.000", "1.20E+5", "-3.14159265e-8",
                    "99999999999999999.9", "9223372036854775808", "0.000000000000000123400",
                    "-1234567890123456789.0123400e-12"};
            default -> new String[] {"9.99"};
        };
        var extras = new StringBuilder();
        String[] values = switch (workload) {
            case WIDE -> new String[] {"[true,null]"};
            case WIDE_VARIED, ALTERNATING, IRREGULAR -> new String[] {
                    "false", "null", "-12.40e+2", "\"café\\n東京\"", "{\"ok\":false}",
                    "[1, \"two\", true]", "[]", "[false, true, null]"};
            case WIDE_STRINGS -> new String[] {"\"ok\"", "\"abcdefg\"", "\"12345678\"",
                    "\"a longer ASCII string with a \\\"quote\\\" and a \\\\ slash\""};
            case WIDE_UTF8 -> new String[] {"\"café\\n東京\"", "\"Grüße aus München\"", "\"日本語の文章\"",
                    "\"😀🍎🌍\\t🚀\""};
            case WIDE_ARRAYS -> new String[] {"[1, \"two\", true]", "[null, -12.50, 123, false]",
                    "[\"first\",\"second\",0,1,2]", "[false,[1,2],{\"ok\":true}]"};
            default -> null;
        };
        int[] lengths = new int[33];
        if (values != null) {
            String key = workload == Workload.WIDE ? "extra" : "info";
            for (int i = 0; i + 1 < lengths.length; i++) {
                extras.append(",\"").append(key).append(i).append("\":").append(values[i % values.length]);
                lengths[i + 1] = extras.length();
            }
        }
        var sizes = new java.util.Random(42);
        for (long id = 1; id <= workload.count; id++) {
            String price = prices[(int) ((id - 1) % prices.length)];
            String label = switch (workload) {
                case REPEATED -> "Standard";
                case REPEATED_UTF8 -> "Café 東京 🍎";
                case EMPTY -> "";
                default -> prefix + id;
            };
            expected.add(new Product(id, label, new BigDecimal(price)));
            String colon = workload == Workload.SPACED ? " : " : ":";
            String key = "\"id\"" + colon + id;
            String encoded = workload == Workload.ESCAPED
                    ? "Caf\\u00e9 \\u6771\\u4eac \\ud83c\\udf4e " + id : label;
            String name = "\"name\"" + colon + "\"" + encoded + "\"";
            String amount = "\"price\"" + colon + price;
            String fields = workload == Workload.SHUFFLED ? switch ((int) (id % 6)) {
                case 0 -> String.join(",", key, name, amount);
                case 1 -> String.join(",", name, amount, key);
                case 2 -> String.join(",", amount, key, name);
                case 3 -> String.join(",", key, amount, name);
                case 4 -> String.join(",", amount, name, key);
                default -> String.join(",", name, key, amount);
            } : String.join(",", key, name, amount);
            int length = switch (workload) {
                case ALTERNATING -> id % 2 == 0 ? extras.length() : 0;
                case IRREGULAR -> lengths[sizes.nextInt(lengths.length)];
                default -> extras.length();
            };
            input.add("{" + fields + extras.substring(0, length) + "}");
        }
        bytes = input.toString().getBytes(StandardCharsets.UTF_8);
        if (!expected.equals(jjson()) || !expected.equals(jackson())) {
            throw new IllegalStateException("Product projection mismatch for " + workload);
        }
        var streamed = new ArrayList<Product>();
        ProductArrayReader.forEach(new ByteArrayInputStream(bytes), streamed::add);
        if (!expected.equals(streamed)) {
            throw new IllegalStateException("JJSON stream mismatch for " + workload);
        }
        for (int pass = 0; pass < 2; pass++) {
            streamed.clear();
            session.forEach(new ByteArrayInputStream(bytes), streamed::add);
            if (!expected.equals(streamed)) {
                throw new IllegalStateException("JJSON session mismatch for " + workload);
            }
        }
        streamed.clear();
        jacksonStream(new ByteArrayInputStream(bytes), streamed::add);
        if (!expected.equals(streamed)) {
            throw new IllegalStateException("Jackson 2 stream mismatch for " + workload);
        }
        streamed.clear();
        Jackson3Products.read(new ByteArrayInputStream(bytes), streamed::add);
        if (!expected.equals(streamed)) {
            throw new IllegalStateException("Jackson 3 stream mismatch for " + workload);
        }
        streamed.clear();
        dsl.read(new ByteArrayInputStream(bytes), streamed::add);
        if (!expected.equals(streamed)) {
            throw new IllegalStateException("DSL-JSON stream mismatch for " + workload);
        }
    }

    @Benchmark
    public List<Product> jjson() {
        return ProductArrayReader.read(bytes);
    }

    @Benchmark
    public List<Product> jackson() throws IOException {
        try (JsonParser parser = FACTORY.createParser(bytes)) {
            require(parser.nextToken(), JsonToken.START_ARRAY);
            var products = new ArrayList<Product>();
            while (parser.nextToken() != JsonToken.END_ARRAY) {
                products.add(product(parser));
            }
            require(parser.nextToken(), null);
            return List.copyOf(products);
        }
    }

    @Benchmark
    public void streamJjsonSession(Blackhole results) throws IOException {
        session.forEach(new ByteArrayInputStream(bytes), results::consume);
    }

    @Benchmark
    public void streamJjson(Blackhole results) throws IOException {
        ProductArrayReader.forEach(new ByteArrayInputStream(bytes), results::consume);
    }

    @Benchmark
    public void streamJackson(Blackhole results) throws IOException {
        jacksonStream(new ByteArrayInputStream(bytes), results::consume);
    }

    @Benchmark
    public void streamJackson3(Blackhole results) throws IOException {
        Jackson3Products.read(new ByteArrayInputStream(bytes), results::consume);
    }

    @Benchmark
    public void streamDslJson(Blackhole results) throws IOException {
        dsl.read(new ByteArrayInputStream(bytes), results::consume);
    }

    static void jacksonStream(InputStream input, Consumer<Product> sink) throws IOException {
        try (JsonParser parser = FACTORY.createParser(input)) {
            require(parser.nextToken(), JsonToken.START_ARRAY);
            while (parser.nextToken() != JsonToken.END_ARRAY) {
                sink.accept(product(parser));
            }
            require(parser.nextToken(), null);
        }
    }

    private static Product product(JsonParser parser) throws IOException {
        require(parser.currentToken(), JsonToken.START_OBJECT);
        Long id = null;
        String name = null;
        BigDecimal price = null;
        for (String key = parser.nextFieldName(); key != null; key = parser.nextFieldName()) {
            JsonToken token = parser.nextToken();
            switch (key) {
                case "id" -> {
                    require(token, JsonToken.VALUE_NUMBER_INT);
                    id = parser.getLongValue();
                }
                case "name" -> {
                    require(token, JsonToken.VALUE_STRING);
                    name = parser.getText();
                }
                case "price" -> {
                    if (!token.isNumeric()) {
                        throw new IOException("Expected a numeric price");
                    }
                    price = parser.getDecimalValue();
                }
                default -> parser.skipChildren();
            }
        }
        require(parser.currentToken(), JsonToken.END_OBJECT);
        if (id == null || name == null || price == null) {
            throw new IOException("Incomplete product");
        }
        return new Product(id, name, price);
    }

    private static void require(JsonToken token, JsonToken expected) throws IOException {
        if (token != expected) {
            throw new IOException("Expected " + expected + ", got " + token);
        }
    }

    public static void main(String[] args) throws IOException {
        for (Workload workload : Workload.values()) {
            var trial = new ProductArrays();
            trial.workload = workload;
            trial.prepare();
            System.out.println(workload + " matched " + workload.count + " products (" + trial.bytes.length + " bytes)");
        }
    }
}
