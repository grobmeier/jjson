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
package de.grobmeier.jjson.internal.codegen;

import de.grobmeier.jjson.annotation.GenerateJsonWriter;
import de.grobmeier.jjson.stream.DynamicJson;
import de.grobmeier.jjson.stream.JsonField;
import de.grobmeier.jjson.stream.JsonReadException;
import de.grobmeier.jjson.stream.JsonReadLimits;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.OutputStream;
import java.lang.reflect.InvocationTargetException;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import static de.grobmeier.jjson.internal.codegen.HttpReaderCompiler.*;
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.Assert.*;

public class RecordWriterTest {
    @Rule public final TemporaryFolder temporary = new TemporaryFolder();

    private static final String MODEL = "public record Item(String name) {}";

    private static final class Fixture extends URLClassLoader {
        final Class<?> type;
        final Class<?> writer;

        Fixture(Path root) throws Exception {
            super(new URL[]{root.toUri().toURL()}, RecordWriterTest.class.getClassLoader());
            type = loadClass("example.Item");
            writer = loadClass("example.ItemWriter");
        }

        Object item(Object... values) throws Exception {
            return type.getConstructors()[0].newInstance(values);
        }

        byte[] bytes(Object value) throws Exception {
            return (byte[]) writer.getMethod("write", type).invoke(null, value);
        }

        String text(Object value) throws Exception {
            return (String) writer.getMethod("writeString", type).invoke(null, value);
        }

        void send(Object value, OutputStream stream) throws Exception {
            writer.getMethod("writeTo", type, OutputStream.class).invoke(null, value, stream);
        }

        Object read(String json) throws Exception {
            return loadClass("example.ItemReader").getMethod("read", byte[].class).invoke(null, json.getBytes(UTF_8));
        }

        JsonReadException reject(String json, String code, String path) {
            var error = assertThrows(InvocationTargetException.class, () -> read(json));
            var failure = (JsonReadException) error.getCause();
            assertEquals(json, code, failure.getCode().name());
            assertEquals(json, path, failure.getPointer());
            return failure;
        }

        void invalid(Object value) {
            var stream = new ByteArrayOutputStream();
            for (var error : List.of(
                    assertThrows(InvocationTargetException.class, () -> bytes(value)),
                    assertThrows(InvocationTargetException.class, () -> text(value)),
                    assertThrows(InvocationTargetException.class, () -> send(value, stream)))) {
                assertEquals(IllegalArgumentException.class, error.getCause().getClass());
                assertEquals("Invalid JSON document.", error.getCause().getMessage());
                assertNull(error.getCause().getCause());
            }
            assertEquals(0, stream.size());
        }
    }

    private Fixture fixture(String model) throws Exception {
        Path root = temporary.newFolder().toPath();
        String isolated = location(GenerateJsonWriter.class) + File.pathSeparator + location(JsonReadLimits.class);
        compile(root, model, isolated, null);
        return new Fixture(root);
    }

    @Test
    public void writerOnlyHandlesEscapingAndLimitsBeforeTouchingTheDestination() throws Exception {
        String json = "{\"name\":\"é🚲\\u003c\"}";
        int size = json.getBytes(UTF_8).length;
        try (var f = fixture("@GenerateJsonWriter(maxBytes=" + size + ") " + MODEL)) {
            assertThrows(ClassNotFoundException.class, () -> f.loadClass("example.ItemReader"));
            var item = f.item("é🚲<");
            var first = f.bytes(item);
            assertArrayEquals(json.getBytes(UTF_8), first);
            first[0] = 0;
            assertArrayEquals(json.getBytes(UTF_8), f.bytes(item));
            assertEquals(json, f.text(item));
            var out = new ByteArrayOutputStream() {
                @Override public void flush() { fail("Unexpected flush"); }
                @Override public void close() { fail("Unexpected close"); }
            };
            f.send(item, out);
            assertEquals(json, out.toString(UTF_8));
            f.invalid(f.item("é🚲<!"));
            f.invalid(f.item("\ud800"));
            f.invalid(f.item((Object) null));
            f.invalid(null);
            var transport = new IOException("transport");
            var broken = new OutputStream() {
                @Override public void write(int b) throws IOException { throw transport; }
            };
            assertSame(transport, assertThrows(InvocationTargetException.class, () -> f.send(item, broken)).getCause());
        }
    }

    @Test
    public void nestedRecordsPreservePresenceAndUseOnlyNamedComponents() throws Exception {
        try (var f = fixture("""
                import java.util.List;
                import java.math.BigDecimal;
                import de.grobmeier.jjson.stream.JsonField;
                @GenerateJsonWriter @GenerateJsonReader
                public record Item(@JsonOptional String absent, @JsonNullable String note,
                        @JsonOptional @JsonNullable JsonField<Boolean> flag, List<Child> items) {
                    public record Child(@JsonName("unit-price") BigDecimal price, int count) {}
                    public String getHidden() { throw new AssertionError(); }
                }
                """)) {
            var child = f.loadClass("example.Item$Child").getConstructors()[0].newInstance(new BigDecimal("1.20"), 0);
            for (var flag : List.of(new JsonField<Boolean>(false, null),
                    new JsonField<Boolean>(true, null), new JsonField<>(true, false))) {
                var item = f.item(null, null, flag, List.of(child));
                var field = flag.isPresent() ? "\"flag\":" + flag.value() + "," : "";
                var json = "{\"note\":null," + field + "\"items\":[{\"unit-price\":1.20,\"count\":0}]}";
                assertEquals(json, f.text(item));
                assertEquals(item, f.read(json));
            }
            f.invalid(f.item(null, null, null, List.of()));
            f.invalid(f.item(null, null, new JsonField<>(false, null), Arrays.asList(child, null)));
        }
    }

    @Test
    public void invalidAccessorDetailsStayPrivate() throws Exception {
        try (var f = fixture("""
                @GenerateJsonWriter public record Item(boolean enabled, String name) {
                    public String name() { throw new IllegalStateException("private detail"); }
                }
                """)) {
            f.invalid(f.item(true, "private data"));
        }
    }

    @Test
    public void intRequiresAnIntegerTokenAndReportsTheAliasedPointer() throws Exception {
        try (var f = fixture("""
                @GenerateJsonWriter @GenerateJsonReader
                public record Item(@JsonName("i/~") int count, long id, boolean enabled) {}
                """)) {
            for (int count : new int[]{Integer.MIN_VALUE, 0, Integer.MAX_VALUE}) {
                Object item = f.item(count, Long.MIN_VALUE, false);
                assertEquals(item, f.read(f.text(item)));
                assertEquals(f.item(count, 2L, true),
                        f.read("{\"i/~\":" + count + ",\"id\":2.0,\"enabled\":true}"));
            }
            for (var test : List.of(
                    List.of("", "REQUIRED"), List.of(",\"i/~\":null", "TYPE"),
                    List.of(",\"i/~\":2.0", "TYPE"), List.of(",\"i/~\":2e0", "TYPE"),
                    List.of(",\"i/~\":2147483648", "INTEGER_RANGE"), List.of(",\"i/~\":-2147483649", "INTEGER_RANGE"),
                    List.of(",\"i/~\":1,\"i/~\":2", "DUPLICATE"))) {
                String json = "{\"id\":1,\"enabled\":false" + test.get(0) + "}";
                var error = assertThrows(InvocationTargetException.class, () -> f.read(json));
                var failure = (JsonReadException) error.getCause();
                assertEquals(test.get(1), failure.getCode().name());
                assertEquals("/i~1~0", failure.getPointer());
            }
        }
    }

    @Test
    public void validatesLimitsAndRespectsSourceOwnershipOnRecompilation() throws Exception {
        Path root = temporary.newFolder().toPath();
        for (String invalid : List.of("-1", "0", "Integer.MAX_VALUE")) {
            compile(root, "@GenerateJsonWriter(maxBytes=" + invalid + ") " + MODEL, null, "maxBytes");
        }
        var source = root.resolve("example/ItemWriter.java");
        compile(root, "@GenerateJsonWriter(maxBytes=1) " + MODEL, null, null);
        String original = Files.readString(source);
        compile(root, "@GenerateJsonWriter(maxBytes=Integer.MAX_VALUE-1) " + MODEL, null, null);
        assertNotEquals(original, Files.readString(source));
        Files.writeString(source, "// application");
        compile(root, "@GenerateJsonReader @GenerateJsonWriter " + MODEL, null, "already exists");
        assertEquals("// application", Files.readString(source));
        assertFalse(Files.exists(root.resolve("example/ItemReader.java")));
    }

    @Test
    public void strictLongChecksTokenThenRangeAtTheAliasedPath() throws Exception {
        try (var f = fixture("""
                @GenerateJsonWriter @GenerateJsonReader
                public record Item(java.util.List<Child> items) {
                    public record Child(@JsonName("rev/~") @JsonIntegerToken(min=0, max=9_007_199_254_740_991L) long id) {}
                }
                """)) {
            String prefix = "{\"items\":[{\"rev/~\":\n  ";
            String path = "/items/0/rev~1~0";
            for (String token : List.of("0", "2", "9007199254740991")) {
                assertEquals(prefix.replace("\n  ", "") + token + "}]}",
                        f.text(f.read(prefix + token + "}]}")));
            }
            for (var test : List.of(
                    List.of("2.0", "TYPE"), List.of("1e0", "TYPE"), List.of("2E+0", "TYPE"),
                    List.of("9223372036854775808.0", "TYPE"), List.of("\"2\"", "TYPE"), List.of("null", "TYPE"),
                    List.of("-1", "MINIMUM"), List.of("9007199254740992", "MAXIMUM"),
                    List.of("-9223372036854775809", "INTEGER_RANGE"), List.of("9223372036854775808", "INTEGER_RANGE"))) {
                var failure = f.reject(prefix + test.get(0) + "}]}", test.get(1), path);
                assertEquals(prefix.length(), failure.getByteOffset());
                assertEquals(2, failure.getLine());
                assertEquals(3, failure.getColumn());
            }
            f.reject("{\"items\":[{}]}", "REQUIRED", path);
            for (String token : List.of("2.", "1e", "1e-", "-", "01", "1x", "+2")) {
                f.reject(prefix + token + "}]}", "SYNTAX", path);
            }
            var child = f.loadClass("example.Item$Child").getConstructors()[0];
            for (long value : new long[]{-1, 9007199254740992L}) {
                f.invalid(f.item(List.of(child.newInstance(value))));
            }
        }
    }

    @Test
    public void strictLongPreservesPresenceAndLeavesOrdinaryLongsAlone() throws Exception {
        try (var f = fixture("""
                import de.grobmeier.jjson.stream.JsonField;
                @GenerateJsonReader @GenerateJsonWriter
                public record Item(@JsonIntegerToken Long id, long plain, Long other,
                        @JsonOptional @JsonNullable @JsonIntegerToken(min=2,max=2) JsonField<Long> optional) {}
                """)) {
            for (long value : new long[]{Long.MIN_VALUE, -1, 0, Long.MAX_VALUE}) {
                String start = "{\"id\":" + value + ",\"plain\":2.0,\"other\":1e0";
                for (String suffix : List.of("}", ",\"optional\":null}", ",\"optional\":2}")) {
                    var item = f.read(start + suffix);
                    assertEquals("{\"id\":" + value + ",\"plain\":2,\"other\":1" + suffix, f.text(item));
                }
                f.reject(start + ",\"optional\":2.0}", "TYPE", "/optional");
                f.reject(start + ",\"optional\":1}", "MINIMUM", "/optional");
                f.reject(start + ",\"optional\":3}", "MAXIMUM", "/optional");
            }
            f.invalid(f.item(2L, 2L, 1L, new JsonField<>(true, 3L)));
        }
    }

    @Test
    public void rejectsMisplacedAndInvertedTokenRules() throws Exception {
        for (String type : List.of("int", "Integer", "java.util.List<Long>", "de.grobmeier.jjson.stream.JsonField<String>")) {
            compile(temporary.newFolder().toPath(),
                    "@GenerateJsonReader public record Item(@JsonIntegerToken " + type + " id) {}", null, "only on long");
        }
        compile(temporary.newFolder().toPath(),
                "@GenerateJsonWriter public record Item(@JsonIntegerToken(min=3,max=2) long id) {}", null, "min");
    }

    @Test
    public void dynamicObjectsKeepJsonValuesAndRejectUnmappedObjects() throws Exception {
        try (var f = fixture("""
                import java.util.Map;
                @GenerateJsonWriter public record Item(
                        @JsonName("payload") @JsonDynamicObject Map<String, Object> data,
                        @JsonOptional @JsonDynamicObject Map<String, Object> omitted,
                        @JsonNullable @JsonDynamicObject Map<String, Object> note) {}
                """)) {
            var data = new LinkedHashMap<String, Object>();
            data.put("empty", null);
            var shared = Arrays.asList(true, null, new BigDecimal("2.50"), new BigInteger("9223372036854775808"));
            data.put("a", shared);
            data.put("b", shared);
            data.put("emoji🚲", "<\"");
            String expected = "{\"payload\":" + new String(DynamicJson.DEFAULT.write(data), UTF_8) + ",\"note\":null}";
            assertEquals(expected, f.text(f.item(data, null, null)));
            f.invalid(f.item(null, null, null));
            var duplicate = new java.util.IdentityHashMap<String, Object>();
            duplicate.put(new String("x"), 1);
            duplicate.put(new String("x"), 2);
            var cycle = new LinkedHashMap<String, Object>();
            cycle.put("self", cycle);
            Object bean = new Object() {
                public String getHidden() { throw new AssertionError("Getter called"); }
                @Override public String toString() { throw new AssertionError("Unmapped value converted"); }
            };
            for (var bad : List.of(duplicate, cycle, Map.of(1, "key"), Map.of("a", List.of(bean)),
                    Map.of("number", Double.NaN), Map.of("key", "\ud800"), Map.of("\ud800", 0))) {
                f.invalid(f.item(data, null, bad));
            }
        }
    }

    @Test
    public void dynamicObjectsShareDocumentAndDepthLimits() throws Exception {
        String model = """
                import java.util.Map;
                @GenerateJsonWriter public record Item(java.util.List<Child> items) {
                    public record Child(@JsonDynamicObject Map<String, Object> data) {}
                }
                """;
        try (var f = fixture(model)) {
            var child = f.loadClass("example.Item$Child").getConstructors()[0];
            // Root, array, child record and dynamic map occupy four levels.
            Object value = 0;
            for (int i = 0; i < 124; i++) value = List.of(value);
            f.bytes(f.item(List.of(child.newInstance(Map.of("k", value)))));
            f.invalid(f.item(List.of(child.newInstance(Map.of("k", List.of(value))))));
        }
        try (var f = fixture(model.replace("@GenerateJsonWriter", "@GenerateJsonWriter(maxBytes=65)"))) {
            var child = f.loadClass("example.Item$Child").getConstructors()[0];
            var left = child.newInstance(Map.of("v", "🚲"));
            var right = child.newInstance(Map.of("v", ""));
            int extra = 65 - f.bytes(f.item(List.of(left, right))).length;
            assertEquals(65, f.bytes(f.item(List.of(left, child.newInstance(Map.of("v", "x".repeat(extra)))))).length);
            f.invalid(f.item(List.of(left, child.newInstance(Map.of("v", "x".repeat(extra + 1))))));
        }
    }

    @Test
    public void dynamicObjectsEnforceEachStreamLimit() throws Exception {
        try (var f = fixture("""
                import java.util.Map;
                @GenerateJsonWriter public record Item(@JsonDynamicObject Map<String,Object> value) {}
                """)) {
            String full = "x".repeat(262144);
            f.bytes(f.item(Map.of(full, full)));
            f.invalid(f.item(Map.of(full + "x", 0)));
            f.invalid(f.item(Map.of("x", full + "x")));
            f.bytes(f.item(Map.of("n", BigInteger.TEN.pow(1023))));
            f.invalid(f.item(Map.of("n", BigInteger.TEN.pow(1024))));
            f.bytes(f.item(Map.of("a", java.util.Collections.nCopies(65536, 0))));
            f.invalid(f.item(Map.of("a", java.util.Collections.nCopies(65537, 0))));
            var data = new LinkedHashMap<String, Object>();
            for (int i = 0; i < 65536; i++) data.put(String.valueOf(i), i);
            f.bytes(f.item(data));
            data.put("extra", 0);
            f.invalid(f.item(data));
        }
    }

    @Test
    public void dynamicObjectsRequireAnExplicitWriteOnlyMap() throws Exception {
        for (String type : List.of("Map", "Map<String,?>", "Map<String,String>", "Map<Integer,Object>",
                "java.util.HashMap<String,Object>", "Object")) {
            compile(temporary.newFolder().toPath(),
                    "import java.util.Map; @GenerateJsonWriter public record Item(@JsonDynamicObject "
                            + type + " data) {}", null, "Map<String, Object>");
        }
        compile(temporary.newFolder().toPath(), """
                @GenerateJsonReader @GenerateJsonWriter public record Item(Child child) {
                    public record Child(@JsonDynamicObject java.util.Map<String, Object> data) {}
                }
                """, null, "only in writer graphs");
        compile(temporary.newFolder().toPath(),
                "@GenerateJsonWriter public record Item(java.util.Map<String, Object> data) {}", null, "Unsupported");
    }

    @Test
    public void finiteDoublesAreOutputOnlyAndObservePresenceRules() throws Exception {
        try (var f = fixture("""
                import de.grobmeier.jjson.stream.JsonField;
                @GenerateJsonWriter
                public record Item(double amount, @JsonNullable Double rate, @JsonOptional Double extra,
                        @JsonOptional @JsonNullable JsonField<Double> fee, java.util.List<Double> samples) {}
                """)) {
            for (double d : new double[]{0, -0.0, 0.07, -1.23, 1e8, Double.MAX_VALUE, Double.MIN_VALUE}) {
                var item = f.item(d, null, null, new JsonField<Double>(false, null), List.of(d));
                String expected = "{\"amount\":" + d + ",\"rate\":null,\"samples\":[" + d + "]}";
                assertEquals(expected, f.text(item));
                assertArrayEquals(expected.getBytes(UTF_8), f.bytes(item));
                var stream = new ByteArrayOutputStream();
                f.send(item, stream);
                assertEquals(expected, stream.toString(UTF_8));
            }
            assertEquals("{\"amount\":1.0,\"rate\":0.0,\"extra\":-0.0,\"fee\":null,\"samples\":[]}",
                    f.text(f.item(1.0, 0.0, -0.0, new JsonField<Double>(true, null), List.of())));
            for (double bad : new double[]{Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY}) {
                var fee = new JsonField<>(true, 0.0);
                f.invalid(f.item(bad, null, null, fee, List.of()));
                f.invalid(f.item(0.0, bad, null, fee, List.of()));
                f.invalid(f.item(0.0, null, bad, fee, List.of()));
                f.invalid(f.item(0.0, null, null, new JsonField<>(true, bad), List.of()));
                f.invalid(f.item(0.0, null, null, fee, List.of(1.0, bad)));
            }
        }
        for (String type : List.of("double", "Double", "java.util.List<Double>")) {
            compile(temporary.newFolder().toPath(),
                    "@GenerateJsonReader @GenerateJsonWriter public record Item(" + type + " n) {}",
                    null, "Unsupported component type");
        }
        compile(temporary.newFolder().toPath(), "@GenerateJsonWriter public record Item(@JsonNullable double n) {}",
                null, "Use Double");
        try (var f = fixture("@GenerateJsonWriter(maxBytes=9) public record Item(Double n) {}")) {
            assertEquals("{\"n\":0.0}", f.text(f.item(0.0)));
            f.invalid(f.item(-0.0));
            f.invalid(f.item((Object) null));
        }
    }
}
