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

import de.grobmeier.jjson.annotation.GenerateJsonReader;
import de.grobmeier.jjson.stream.JsonField;
import de.grobmeier.jjson.stream.JsonReadLimits;
import jakarta.ws.rs.InternalServerErrorException;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.ext.MessageBodyWriter;
import jakarta.ws.rs.ext.Provider;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.OutputStream;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpOutputMessage;
import org.springframework.http.MediaType;
import org.springframework.http.converter.GenericHttpMessageConverter;
import org.springframework.http.converter.HttpMessageConverter;
import org.springframework.http.converter.HttpMessageNotWritableException;

import static de.grobmeier.jjson.internal.codegen.HttpReaderCompiler.*;
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.Assert.*;

public class HttpWriterTest {
    private static final String MODEL = "public record Item(@JsonName(\"key\") String value) {}";
    private static final String JSON = "{\"key\":\"é\"}";
    private static final int SIZE = JSON.getBytes(UTF_8).length;

    @Rule public final TemporaryFolder temporary = new TemporaryFolder();

    private static final class Output extends ByteArrayOutputStream implements HttpOutputMessage {
        final HttpHeaders headers = new HttpHeaders();
        boolean closed;
        boolean opened;
        IOException failure;

        @Override public HttpHeaders getHeaders() { return headers; }
        @Override public OutputStream getBody() throws IOException {
            opened = true;
            if (failure != null) throw failure;
            return this;
        }
        @Override public void close() { closed = true; }
    }

    private static final class Fixture extends URLClassLoader {
        final Class<?> type;

        Fixture(Path root) throws Exception {
            super(new URL[]{root.toUri().toURL()}, HttpWriterTest.class.getClassLoader());
            type = loadClass("example.Item");
        }

        Object item(Object... values) throws Exception {
            return type.getConstructors()[0].newInstance(values);
        }

        @SuppressWarnings("unchecked")
        MessageBodyWriter<Object> jakarta() throws Exception {
            return (MessageBodyWriter<Object>) loadClass("example.ItemBodyWriter").getConstructor().newInstance();
        }

        @SuppressWarnings("unchecked")
        HttpMessageConverter<Object> spring() throws Exception {
            return (HttpMessageConverter<Object>) loadClass("example.ItemHttpMessageConverter").getConstructor().newInstance();
        }
    }

    private Fixture fixture(String model) throws Exception {
        Path root = temporary.newFolder().toPath();
        compile(root, model, null, null);
        return new Fixture(root);
    }

    @Test
    public void standaloneAndHttpWritersAgreeAndEnforceSeparateLimits() throws Exception {
        String model = """
                @GenerateJsonWriter(maxBytes=40) @SpringMvcWriter(maxBytes=41) @JakartaRestWriter(maxBytes=42)
                public record Item(int id, boolean ok, @JsonName("key") String value) {}
                """;
        try (var f = fixture(model)) {
            var mvc = f.spring();
            var jakarta = f.jakarta();
            var write = f.loadClass("example.ItemWriter").getMethod("write", f.type);
            String expected = "{\"id\":-17,\"ok\":false,\"key\":\"";
            for (int length = 40; length <= 43; length++) {
                String text = "a".repeat(length - expected.length() - 2);
                Object item = f.item(-17, false, text);
                byte[] bytes = (expected + text + "\"}").getBytes(UTF_8);
                if (length <= 40) {
                    assertArrayEquals(bytes, (byte[]) write.invoke(null, item));
                } else {
                    var error = assertThrows(java.lang.reflect.InvocationTargetException.class,
                            () -> write.invoke(null, item));
                    assertTrue(error.getCause() instanceof IllegalArgumentException);
                }
                var springOut = new Output();
                if (length <= 41) {
                    mvc.write(item, null, springOut);
                    assertArrayEquals(bytes, springOut.toByteArray());
                } else {
                    invalid(mvc, item);
                }
                var restOut = new Output();
                if (length <= 42) {
                    jakarta.writeTo(item, f.type, f.type, null, null, null, restOut);
                    assertArrayEquals(bytes, restOut.toByteArray());
                } else {
                    assertThrows(InternalServerErrorException.class, () ->
                            jakarta.writeTo(item, f.type, f.type, null, null, null, restOut));
                    assertEquals(0, restOut.size());
                }
            }
        }
    }

    @Test
    public void warnsAboutJacksonVisibilityOnNestedResponsesOnly() throws Exception {
        Path root = temporary.newFolder().toPath();
        var annotation = Files.createDirectories(root.resolve("com/fasterxml/jackson/annotation")).resolve("JsonIgnore.java");
        Files.writeString(annotation, """
                package com.fasterxml.jackson.annotation;
                @java.lang.annotation.Target({java.lang.annotation.ElementType.FIELD, java.lang.annotation.ElementType.METHOD})
                public @interface JsonIgnore {}
                """);
        String model = """
                public record Item(Child details) {
                    public record Child(@com.fasterxml.jackson.annotation.JsonIgnore String hidden) {}
                }
                """;
        String message = "JJSON record writers ignore @JsonIgnore on example.Item.Child";
        assertFalse(compile(root, "@GenerateJsonReader " + model, null, null).contains(message));
        var diagnostic = compile(root, "@SpringMvcWriter @JakartaRestWriter " + model, null, null);
        assertTrue(diagnostic, diagnostic.contains(message));
        assertEquals(diagnostic.indexOf(message), diagnostic.lastIndexOf(message));
        assertTrue(compile(root, "@GenerateJsonWriter " + model, null, null).contains(message));
    }

    @Test
    public void writerOnlySelectsExactJsonAndLeavesDestinationOpen() throws Exception {
        try (var f = fixture("@SpringMvcWriter " + MODEL)) {
            var mvc = f.spring();
            assertThrows(ClassNotFoundException.class, () -> f.loadClass("example.ItemReader"));
            assertFalse(mvc.canRead(f.type, MediaType.APPLICATION_JSON));
            assertThrows(UnsupportedOperationException.class, () -> mvc.read(null, null));
            assertTrue(mvc.canWrite(f.type, null));
            assertTrue(mvc.canWrite(f.type, MediaType.parseMediaType("Application/JSON;charset=UTF-8")));
            assertFalse(mvc.canWrite(String.class, MediaType.APPLICATION_JSON));
            for (String m : List.of("text/json", "application/problem+json", "application/json;charset=ISO-8859-1")) {
                assertFalse(m, mvc.canWrite(f.type, MediaType.parseMediaType(m)));
            }
            var output = new Output();
            mvc.write(f.item("é"), null, output);
            assertEquals(JSON, output.toString(UTF_8));
            assertEquals(MediaType.APPLICATION_JSON, output.headers.getContentType());
            assertFalse(output.closed);
            output.failure = new IOException();
            assertSame(output.failure, assertThrows(IOException.class, () -> mvc.write(f.item("x"), null, output)));
        }
    }

    @Test
    public void retainedTransportArraysNeverContainSubsequentResponses() throws Exception {
        try (var f = fixture("@JakartaRestWriter " + MODEL)) {
            var writer = f.jakarta();
            class RetainingStream extends OutputStream {
                byte[] bytes;
                int length;

                @Override public void write(int b) { fail("Expected one completed response"); }
                @Override public void write(byte[] buffer, int offset, int count) {
                    assertEquals(0, offset);
                    bytes = buffer;
                    length = count;
                }
            }
            var first = new RetainingStream();
            writer.writeTo(f.item("é"), f.type, f.type, null, null, null, first);
            byte[] original = first.bytes.clone();
            for (int length : new int[]{1, 200_000, 3, 5_000, 2}) {
                var out = new RetainingStream();
                String value = "x".repeat(length);
                writer.writeTo(f.item(value), f.type, f.type, null, null, null, out);
                assertNotSame(first.bytes, out.bytes);
                assertArrayEquals(original, first.bytes);
                assertEquals("{\"key\":\"" + value + "\"}", new String(out.bytes, 0, out.length, UTF_8));
                if (length == 3) assertTrue(out.bytes.length <= 65536);
            }
        }
    }

    @Test
    public void sharedConverterKeepsEscapedAndOptionalKeysIsolated() throws Exception {
        try (var f = fixture("""
                @SpringMvcWriter public record Item(@JsonOptional String a,
                        @JsonName("é<&\\\"") String key, boolean ok) {}
                """)) {
            var mvc = f.spring();
            var pool = java.util.concurrent.Executors.newFixedThreadPool(4);
            try {
                var tasks = new java.util.ArrayList<java.util.concurrent.Future<?>>();
                for (int i = 0; i < 80; i++) {
                    String a = i % 2 == 0 ? null : "first";
                    String value = "v" + i + "x".repeat(i * 100);
                    var item = f.item(a, value, false);
                    tasks.add(pool.submit(() -> {
                        var output = new Output();
                        mvc.write(item, null, output);
                        String prefix = a == null ? "{" : "{\"a\":\"first\",";
                        assertEquals(prefix + "\"é\\u003c\\u0026\\\"\":\"" + value + "\",\"ok\":false}",
                                output.toString(UTF_8));
                        return null;
                    }));
                }
                for (var task : tasks) task.get();
            } finally {
                pool.shutdownNow();
            }
        }
    }

    @Test
    public void requestAndResponseLimitsAreIndependent() throws Exception {
        String model = "@GenerateJsonReader @SpringMvcReader(maxBytes=40) @SpringMvcWriter(maxBytes=" + SIZE + ") " + MODEL;
        try (var f = fixture(model)) {
            var mvc = f.spring();
            assertTrue(mvc.canRead(f.type, MediaType.APPLICATION_JSON));
            var output = new Output();
            mvc.write(f.item("é"), MediaType.APPLICATION_JSON, output);
            assertEquals(SIZE, output.size());
            for (String value : new String[]{"é!", "<", "\ud800", null}) {
                invalid(mvc, f.item((Object) value));
            }
        }
    }

    private static void invalid(HttpMessageConverter<Object> mvc, Object value) {
        var output = new Output();
        var error = assertThrows(HttpMessageNotWritableException.class, () -> mvc.write(value, null, output));
        assertEquals("Invalid JSON response.", error.getMessage());
        assertNull(error.getCause());
        assertFalse(output.opened);
        assertNull(output.headers.getContentType());
        assertEquals(0, output.size());
    }

    @Test
    public void nestedValuesRespectNamesPresenceAndDeclarationOrder() throws Exception {
        String model = """
                import java.util.List;
                import java.math.BigDecimal;
                import de.grobmeier.jjson.stream.JsonField;
                @SpringMvcWriter
                public record Item(@JsonOptional String absent,
                        @JsonOptional @JsonNullable String both, @JsonNullable String nullable,
                        @JsonOptional @JsonNullable JsonField<Integer> count, List<Child> children,
                        @JsonOptional List<String> tags, long id, boolean enabled) {
                    public record Child(@JsonName("unit-price") BigDecimal price, String title) {}
                    public String getHidden() { throw new AssertionError(); }
                    public static Item sample() {
                        return new Item(null, null, null, new JsonField<>(true, null),
                            List.of(new Child(new BigDecimal("12.30"), "é🚲")), List.of(), 0, false);
                    }
                }
                """;
        try (var f = fixture(model)) {
            var mvc = f.spring();
            var out = new Output();
            mvc.write(f.type.getMethod("sample").invoke(null), null, out);
            assertEquals("""
                    {"both":null,"nullable":null,"count":null,"children":[{"unit-price":12.30,"title":"é🚲"}],"tags":[],"id":0,"enabled":false}""",
                    out.toString(UTF_8));
            out.reset();
            mvc.write(f.item(null, "a\n\"", "x", new JsonField<>(false, null), List.of(), null, 0L, false), null, out);
            assertEquals("{\"both\":\"a\\n\\\"\",\"nullable\":\"x\",\"children\":[],\"id\":0,\"enabled\":false}", out.toString(UTF_8));
            invalid(mvc, f.item(null, null, null, null, List.of(), null, 0L, false));
            invalid(mvc, f.item(null, null, null, new JsonField<>(true, 1), List.of(), Arrays.asList("x", null), 0L, false));
        }
    }

    @Test
    public void integersRoundTripAtBothSignedBoundaries() throws Exception {
        try (var f = fixture("""
                @GenerateJsonReader @SpringMvcWriter
                public record Item(long id, @JsonNullable Integer index, java.util.List<Long> values) {}
                """)) {
            var mvc = f.spring();
            var reader = f.loadClass("example.ItemReader").getMethod("read", byte[].class);
            var values = List.of(Long.MIN_VALUE, -100L, -10L, -1L, 0L, 9L, 10L, 100L, Long.MAX_VALUE);
            for (int i : new int[]{Integer.MIN_VALUE, 0, Integer.MAX_VALUE}) {
                Object item = f.item((long) i, i, values);
                var output = new Output();
                mvc.write(item, null, output);
                assertEquals(item, reader.invoke(null, output.toByteArray()));
            }
        }
    }

    @Test
    public void invalidPresenceAndAccessorFailuresAreServerErrors() throws Exception {
        try (var f = fixture("""
                import de.grobmeier.jjson.stream.JsonField;
                @SpringMvcWriter public record Item(JsonField<String> value) {
                    public JsonField<String> value() {
                        if (value == null) throw new IllegalStateException("private detail");
                        return value;
                    }
                }
                """)) {
            var mvc = f.spring();
            invalid(mvc, f.item(new JsonField<>(false, null)));
            invalid(mvc, f.item(new JsonField<>(true, null)));
            invalid(mvc, f.item((Object) null));
        }
    }

    @Test
    public void jakartaSelectsOnlyTheExplicitResponseAndHonorsByteLimit() throws Exception {
        try (var f = fixture("@JakartaRestWriter(maxBytes=" + SIZE + ") " + MODEL)) {
            var writer = f.jakarta();
            assertTrue(writer.getClass().isAnnotationPresent(Provider.class));
            assertArrayEquals(new String[]{"application/json"}, writer.getClass().getAnnotation(Produces.class).value());
            assertThrows(ClassNotFoundException.class, () -> f.loadClass("example.ItemReader"));
            assertThrows(ClassNotFoundException.class, () -> f.loadClass("example.ItemBodyReader"));
            var media = jakarta.ws.rs.core.MediaType.valueOf("Application/JSON;charset=UTF-8");
            assertTrue(writer.isWriteable(f.type, f.type, null, media));
            assertFalse(writer.isWriteable(String.class, String.class, null, media));
            assertFalse(writer.isWriteable(f.type, f.type, null, null));
            for (String m : List.of("text/json", "application/problem+json", "application/*",
                    "application/json;charset=ISO-8859-1", "application/json;charset=invalid-encoding")) {
                assertFalse(m, writer.isWriteable(f.type, f.type, null, jakarta.ws.rs.core.MediaType.valueOf(m)));
            }
            var output = new Output();
            writer.writeTo(f.item("é"), f.type, f.type, null, media, null, output);
            assertEquals(JSON, output.toString(UTF_8));
            assertFalse(output.closed);
            output.reset();
            var error = assertThrows(InternalServerErrorException.class, () ->
                    writer.writeTo(f.item("é!"), f.type, f.type, null, media, null, output));
            assertEquals(500, error.getResponse().getStatus());
            assertNull(error.getResponse().getEntity());
            assertEquals(0, output.size());
            var broken = new OutputStream() {
                @Override public void write(int b) throws IOException { throw new IOException("transport"); }
            };
            assertThrows(IOException.class, () -> writer.writeTo(f.item("x"), f.type, f.type, null, media, null, broken));
        }
    }

    @Test
    public void regeneratesAllDirectionsAndCanReturnToReadOnly() throws Exception {
        Path root = temporary.newFolder().toPath();
        String readers = "@GenerateJsonReader @SpringMvcReader @JakartaRestReader " + MODEL;
        compile(root, readers, null, null);
        var path = root.resolve("example/ItemHttpMessageConverter.java");
        var original = Files.readString(path);
        String model = "@SpringMvcWriter @JakartaRestWriter " + readers;
        compile(root, model, null, null);
        compile(root, model, null, null);
        try (var f = new Fixture(root)) {
            assertTrue(f.spring().canRead(f.type, MediaType.APPLICATION_JSON));
            assertTrue(f.spring().canWrite(f.type, MediaType.APPLICATION_JSON));
            assertNotNull(f.jakarta());
            assertNotNull(f.loadClass("example.ItemBodyReader"));
        }
        compile(root, readers, null, null);
        assertEquals(original, Files.readString(path));
    }

    @Test
    public void rejectsInvalidWritersAndPreservesApplicationSources() throws Exception {
        Path root = temporary.newFolder().toPath();
        String isolated = location(GenerateJsonReader.class) + File.pathSeparator + location(JsonReadLimits.class);
        compile(root, "@SpringMvcWriter " + MODEL, isolated, "Spring Web");
        compile(root, "@JakartaRestWriter " + MODEL, isolated, "Jakarta REST API");
        compile(root, "@JakartaRestWriter(maxBytes=Integer.MAX_VALUE) " + MODEL, null, "maxBytes");
        compile(root, "@SpringMvcWriter(maxBytes=0) " + MODEL, null, "maxBytes");
        compile(root, "@SpringMvcWriter public record Item(short id) {}", null, "Unsupported component");
        compile(root, "@SpringMvcReader @SpringMvcWriter " + MODEL, null, "@GenerateJsonReader");
        var path = root.resolve("example/ItemHttpMessageConverter.java");
        Files.createDirectories(path.getParent());
        Files.writeString(path, "// application");
        compile(root, "@GenerateJsonReader @SpringMvcWriter " + MODEL, null, "already exists");
        assertEquals("// application", Files.readString(path));
        assertFalse(Files.exists(root.resolve("example/ItemReader.java")));
    }

    @Test
    public void strictLongBoundsApplyBeforeHttpOutput() throws Exception {
        try (var f = fixture("""
                @SpringMvcWriter @JakartaRestWriter
                public record Item(@JsonIntegerToken(min=-1, max=1) long id) {}
                """)) {
            var jakarta = f.jakarta();
            for (long value : new long[]{-2, 2}) {
                var item = f.item(value);
                invalid(f.spring(), item);
                var output = new Output();
                assertThrows(InternalServerErrorException.class, () ->
                        jakarta.writeTo(item, f.type, f.type, null, null, null, output));
                assertEquals(0, output.size());
            }
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    public void listWriterRequiresTheExactDeclaredTypeEvenForEmptyLists() throws Exception {
        try (var f = fixture("""
                import java.util.List;
                @SpringMvcListWriter(maxItems=2, maxBytes=19)
                public record Item(int n) {
                    public List<Item> items() { return null; }
                    public List<String> others() { return null; }
                    public List<? extends Item> wildcard() { return null; }
                    public <T> List<T> generic() { return null; }
                    public java.util.Collection<Item> collection() { return null; }
                }
                """)) {
            var mvc = (GenericHttpMessageConverter<Object>) f.loadClass("example.ItemListHttpMessageConverter")
                    .getConstructor().newInstance();
            assertThrows(ClassNotFoundException.class, () -> f.loadClass("example.ItemHttpMessageConverter"));
            var type = f.type.getMethod("items").getGenericReturnType();
            assertTrue(mvc.canWrite(type, List.of().getClass(), null));
            assertTrue(mvc.canWrite(type, java.util.ArrayList.class, MediaType.APPLICATION_JSON));
            assertFalse(mvc.canWrite(type, Object.class, null));
            assertFalse(mvc.canWrite(List.class, null));
            assertEquals(List.of(MediaType.APPLICATION_JSON), mvc.getSupportedMediaTypes(List.of().getClass()));
            assertTrue(mvc.getSupportedMediaTypes(String.class).isEmpty());
            assertFalse(mvc.canWrite(List.class, List.class, null));
            assertFalse(mvc.canWrite(null, List.class, null));
            assertFalse(mvc.canRead(type, null, MediaType.APPLICATION_JSON));
            assertFalse(mvc.canWrite(type, List.class, MediaType.parseMediaType("application/json;charset=UTF-16")));
            assertFalse(mvc.canWrite(type, List.class, MediaType.parseMediaType("application/vnd.test+json")));
            for (String method : List.of("others", "wildcard", "generic", "collection")) {
                assertFalse(mvc.canWrite(f.type.getMethod(method).getGenericReturnType(), List.class, null));
            }
            var empty = new Output();
            mvc.write(List.of(), type, null, empty);
            assertEquals("[]", empty.toString(UTF_8));
            var exact = new Output();
            Object a = f.item(1);
            mvc.write(List.of(a, f.item(222)), type, null, exact);
            assertEquals("[{\"n\":1},{\"n\":222}]", exact.toString(UTF_8));
            for (var bad : List.of(List.of(a, f.item(2222)), List.of(a, "wrong"), Arrays.asList(a, null))) {
                var out = new Output();
                var ex = assertThrows(HttpMessageNotWritableException.class, () -> mvc.write(bad, type, null, out));
                assertNull(ex.getCause());
                assertFalse(out.opened);
                assertEquals(0, out.size());
            }
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    public void listItemLimitIsIndependentOfTheSingleRecordWriter() throws Exception {
        try (var f = fixture("""
                @SpringMvcListWriter(maxItems=1) @SpringMvcWriter
                public record Item(int n) {
                    public java.util.List<Item> items() { return null; }
                }
                """)) {
            assertTrue(f.spring().canWrite(f.type, null));
            var mvc = (GenericHttpMessageConverter<Object>) f.loadClass("example.ItemListHttpMessageConverter")
                    .getConstructor().newInstance();
            var type = f.type.getMethod("items").getGenericReturnType();
            var out = new Output();
            assertThrows(HttpMessageNotWritableException.class, () ->
                    mvc.write(List.of(f.item(1), f.item(2)), type, null, out));
            assertFalse(out.opened);
        }
        for (int limit : new int[]{-1, 65537}) {
            compile(temporary.newFolder().toPath(), "@SpringMvcListWriter(maxItems=" + limit
                    + ") public record Item(int id) {}", null, "maxItems");
        }
    }

    @Test
    public void dynamicObjectsRespectHttpBoundariesAndNeverExposeBeans() throws Exception {
        try (var f = fixture("""
                @SpringMvcWriter @JakartaRestWriter
                public record Item(@JsonDynamicObject java.util.Map<String,Object> data) {}
                """)) {
            var mvc = f.spring();
            var jakarta = f.jakarta();
            var good = f.item(java.util.Map.of("x", List.of(1, 2)));
            var first = new Output();
            var second = new Output();
            mvc.write(good, null, first);
            jakarta.writeTo(good, f.type, f.type, null, null, null, second);
            assertEquals("{\"data\":{\"x\":[1,2]}}", first.toString(UTF_8));
            assertArrayEquals(first.toByteArray(), second.toByteArray());
            var invalid = f.item(java.util.Map.of("x", List.of(1, new Object())));
            invalid(mvc, invalid);
            var rejected = new Output();
            assertThrows(InternalServerErrorException.class, () ->
                    jakarta.writeTo(invalid, f.type, f.type, null, null, null, rejected));
            assertEquals(0, rejected.size());
        }
    }

    @Test
    public void onlySpringOutputAllowsPublicMemberRootsAndRespectsSourceOwnership() throws Exception {
        String model = "public class Item { @SpringMvcWriter public record Page(int id) {} }";
        var root = temporary.newFolder().toPath();
        compile(root, model, null, null);
        var source = root.resolve("example/Item_PageHttpMessageConverter.java");
        assertTrue(Files.readString(source).contains("example.Item.Page"));
        Files.writeString(source, "// application");
        compile(root, model, null, "already exists");
        assertEquals("// application", Files.readString(source));
        for (String invalid : List.of(model.replace("class Item", "class Item<T>"), model.replace("public class", "class"),
                model.replace("@SpringMvcWriter", "@SpringMvcListWriter"),
                model.replace("@SpringMvcWriter", "@SpringMvcWriter @GenerateJsonReader"),
                model.replace("public record", "private record"))) {
            compile(temporary.newFolder().toPath(), invalid, null, "top-level");
        }
        var list = root.resolve("example/ItemListHttpMessageConverter.java");
        Files.writeString(list, "// application");
        compile(root, "@SpringMvcListWriter public record Item(int id) {}", null, "already exists");
        assertEquals("// application", Files.readString(list));
    }

    @Test
    @SuppressWarnings("unchecked")
    public void nestedDoublesAreCheckedBeforeAnyHttpOutput() throws Exception {
        try (var f = fixture("""
                @SpringMvcWriter @SpringMvcListWriter @JakartaRestWriter
                public record Item(Price price) {
                    public record Price(double amount, @JsonNullable Double rate) {}
                    public java.util.List<Item> items() { return null; }
                }
                """)) {
            var mvc = f.spring();
            var jakarta = f.jakarta();
            var list = (GenericHttpMessageConverter<Object>) f.loadClass("example.ItemListHttpMessageConverter")
                    .getConstructor().newInstance();
            var type = f.type.getMethod("items").getGenericReturnType();
            var price = f.loadClass("example.Item$Price").getConstructors()[0];
            var good = f.item(price.newInstance(-0.0, 0.19));
            var expected = "{\"price\":{\"amount\":-0.0,\"rate\":0.19}}";
            var single = new Output();
            var array = new Output();
            var body = new Output();
            mvc.write(good, null, single);
            list.write(List.of(good), type, null, array);
            jakarta.writeTo(good, f.type, f.type, null, null, null, body);
            assertEquals(expected, single.toString(UTF_8));
            assertEquals("[" + expected + "]", array.toString(UTF_8));
            assertEquals(expected, body.toString(UTF_8));
            for (var bad : List.of(f.item(price.newInstance(Double.NaN, null)),
                    f.item(price.newInstance(1.0, Double.NEGATIVE_INFINITY)))) {
                invalid(mvc, bad);
                var rejected = new Output();
                assertThrows(HttpMessageNotWritableException.class, () ->
                        list.write(List.of(good, bad), type, null, rejected));
                assertFalse(rejected.opened);
                assertThrows(InternalServerErrorException.class, () ->
                        jakarta.writeTo(bad, f.type, f.type, null, null, null, rejected));
                assertEquals(0, rejected.size());
            }
        }
    }
}
