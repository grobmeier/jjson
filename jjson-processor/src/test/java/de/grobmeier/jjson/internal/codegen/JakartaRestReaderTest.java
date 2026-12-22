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
import de.grobmeier.jjson.stream.JsonReadLimits;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.WebApplicationException;
import jakarta.ws.rs.core.HttpHeaders;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.MultivaluedHashMap;
import jakarta.ws.rs.ext.MessageBodyReader;
import jakarta.ws.rs.ext.Provider;
import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.lang.annotation.Annotation;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import javax.tools.DiagnosticCollector;
import javax.tools.JavaFileObject;
import javax.tools.ToolProvider;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.Assert.*;

public class JakartaRestReaderTest {
    private static final String BODY = "{\"id\":\"é\"}";
    private static final int SIZE = BODY.getBytes(UTF_8).length;
    private static final String PACKAGE = "package example;\nimport de.grobmeier.jjson.annotation.*;\n";

    @Rule public final TemporaryFolder temporary = new TemporaryFolder();

    @Test
    public void onlyOptedInRecordsNeedJakarta() throws Exception {
        var root = temporary.newFolder().toPath();
        String isolated = location(GenerateJsonReader.class) + File.pathSeparator + location(JsonReadLimits.class);
        String model = "@GenerateJsonReader public record Item(String id) {}";
        compile(root, model, isolated, null);
        assertTrue(Files.exists(root.resolve("example/ItemReader.class")));
        assertFalse(Files.exists(root.resolve("example/ItemBodyReader.java")));
        compile(root, "@JakartaRestReader " + model, isolated, "Jakarta REST API");
    }

    @Test
    public void repeatCompilationKeepsTheOrdinaryReaderAndUpdatesTheLimit() throws Exception {
        var root = temporary.newFolder().toPath();
        var provider = root.resolve("example/ItemBodyReader.java");
        var reader = root.resolve("example/ItemReader.java");
        String model = "@GenerateJsonReader public record Item(String id) {}";
        compile(root, model, null, null);
        var original = Files.readString(reader);
        compile(root, "@JakartaRestReader " + model, null, null);
        assertEquals(original, Files.readString(reader));
        assertTrue(Files.readString(provider).contains("MAX_BYTES = 1048576;"));
        compile(root, "@JakartaRestReader(maxBytes = Integer.MAX_VALUE - 1) " + model, null, null);
        assertTrue(Files.readString(provider).contains("MAX_BYTES = 2147483646;"));
    }

    @Test
    public void selectsOnlyTheAnnotatedTypeAndJson() throws Exception {
        try (var fixture = provider()) {
            var type = fixture.reader.getClass();
            assertTrue(type.isAnnotationPresent(Provider.class));
            assertArrayEquals(new String[]{"application/json"}, type.getAnnotation(Consumes.class).value());
            assertTrue(fixture.accepts(fixture.type, MediaType.valueOf("Application/JSON; charset=UTF-8")));
            assertFalse(fixture.accepts(String.class, MediaType.APPLICATION_JSON_TYPE));
            assertFalse(fixture.accepts(fixture.type, null));
            for (String media : List.of("text/json", "application/problem+json", "application/*", "*/*")) {
                assertFalse(media, fixture.accepts(fixture.type, MediaType.valueOf(media)));
            }
        }
    }

    @Test
    public void handlesPartialReadsAndBoundsUnknownOrEncodedLengths() throws Exception {
        try (var fixture = provider()) {
            for (String encoding : List.of("", "Transfer-Encoding", HttpHeaders.CONTENT_ENCODING)) {
                fixture.headers.clear();
                if (!encoding.isEmpty()) {
                    fixture.headers.putSingle(encoding, "test");
                    fixture.length("1"); // The encoded length cannot describe the decoded stream.
                }
                assertEquals("Item[id=é]", fixture.read(BODY).toString());
                var stream = new ShortReads(BODY + "  ");
                fixture.reject(413, stream);
                assertEquals(1, stream.available());
                assertFalse(stream.closed);
            }
            fixture.headers.clear();
            fixture.length(Integer.toString(SIZE));
            var stream = new ShortReads(BODY);
            assertEquals("Item[id=é]", fixture.read(stream).toString());
            assertFalse(stream.closed);
            fixture.reject(400, new ShortReads(BODY.substring(1)));
            fixture.reject(413, new ShortReads(BODY + " "));
            fixture.length(Integer.toString(SIZE - 1));
            fixture.reject(400, new ShortReads(BODY));
        }
    }

    @Test
    public void checksLengthBeforeReadingAndPreservesIoErrors() throws Exception {
        try (var fixture = provider()) {
            var failure = new IOException("transport");
            var unreadable = new InputStream() {
                @Override public int read() throws IOException { throw failure; }
            };
            for (String invalid : List.of("", "+1", "-1", "3,3", "x", "1.5", "999999bad")) {
                fixture.length(invalid);
                fixture.reject(400, unreadable);
            }
            fixture.length("1");
            fixture.headers.add(HttpHeaders.CONTENT_LENGTH, "2");
            fixture.reject(400, unreadable);
            for (String tooLarge : List.of(Integer.toString(SIZE + 1), "92233720368547758080")) {
                fixture.length(tooLarge);
                fixture.reject(413, unreadable);
            }
            fixture.length("1");
            assertSame(failure, assertThrows(IOException.class, () -> fixture.read(unreadable)));
            fixture.headers.clear();
            assertSame(failure, assertThrows(IOException.class, () -> fixture.read(unreadable)));
            fixture.reject(400, new ShortReads("{}"));
            fixture.reject(400, new ShortReads("{"));
        }
    }

    @Test
    public void preservesConstructorExceptions() throws Exception {
        var root = temporary.newFolder().toPath();
        compile(root, """
                @GenerateJsonReader @JakartaRestReader public record Item(String id) {
                    public Item { throw new IllegalArgumentException("constructor"); }
                }
                """, null, null);
        try (var fixture = new Fixture(root)) {
            var failure = assertThrows(IllegalArgumentException.class, () -> fixture.read(BODY));
            assertEquals("constructor", failure.getMessage());
        }
    }

    private Fixture provider() throws Exception {
        var root = temporary.newFolder().toPath();
        compile(root, "@GenerateJsonReader @JakartaRestReader(maxBytes = " + SIZE
                + ") public record Item(String id) {}", null, null);
        return new Fixture(root);
    }

    private static final class Fixture implements AutoCloseable {
        final URLClassLoader loader;
        final Class<?> type;
        final MessageBodyReader<?> reader;
        final MultivaluedHashMap<String, String> headers = new MultivaluedHashMap<>();

        Fixture(Path root) throws Exception {
            loader = new URLClassLoader(new URL[]{root.toUri().toURL()}, getClass().getClassLoader());
            type = loader.loadClass("example.Item");
            reader = (MessageBodyReader<?>) loader.loadClass("example.ItemBodyReader").getConstructor().newInstance();
        }

        boolean accepts(Class<?> raw, MediaType media) {
            return reader.isReadable(raw, raw, new Annotation[0], media);
        }

        void length(String value) {
            headers.putSingle(HttpHeaders.CONTENT_LENGTH, value);
        }

        Object read(String body) throws IOException {
            return read(new ShortReads(body));
        }

        @SuppressWarnings("unchecked")
        Object read(InputStream stream) throws IOException {
            return ((MessageBodyReader<Object>) reader).readFrom((Class<Object>) type, type, new Annotation[0],
                    MediaType.APPLICATION_JSON_TYPE, headers, stream);
        }

        void reject(int status, InputStream stream) {
            var failure = assertThrows(WebApplicationException.class, () -> read(stream));
            assertEquals(status, failure.getResponse().getStatus());
            assertFalse(failure.getResponse().hasEntity());
            assertNull(failure.getCause());
        }

        @Override public void close() throws IOException { loader.close(); }
    }

    private static final class ShortReads extends ByteArrayInputStream {
        boolean closed;
        ShortReads(String body) { super(body.getBytes(UTF_8)); }
        @Override public int read(byte[] b, int off, int len) {
            return super.read(b, off, Math.min(len, 2));
        }
        @Override public void close() { closed = true; }
    }

    private static String location(Class<?> type) throws Exception {
        return Path.of(type.getProtectionDomain().getCodeSource().getLocation().toURI()).toString();
    }

    private static void compile(Path root, String model, String classpath, String error) throws IOException {
        var input = root.resolve("Item.java");
        Files.writeString(input, PACKAGE + model);
        var compiler = ToolProvider.getSystemJavaCompiler();
        var diagnostics = new DiagnosticCollector<JavaFileObject>();
        try (var files = compiler.getStandardFileManager(diagnostics, Locale.ROOT, null)) {
            var options = List.of("--release", "17", "-d", root.toString(), "-s", root.toString(),
                    "-classpath", classpath == null ? System.getProperty("java.class.path") + File.pathSeparator + root : classpath);
            var task = compiler.getTask(null, files, diagnostics, options, null, files.getJavaFileObjects(input));
            task.setProcessors(List.of(new RecordReaderProcessor()));
            boolean ok = task.call();
            var messages = diagnostics.getDiagnostics().toString();
            assertEquals(messages, error == null, ok);
            if (error != null) assertTrue(messages, messages.contains(error));
        }
    }
}
