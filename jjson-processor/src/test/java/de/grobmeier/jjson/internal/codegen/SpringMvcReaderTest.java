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
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpInputMessage;
import org.springframework.http.MediaType;
import org.springframework.http.converter.HttpMessageConverter;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.server.ResponseStatusException;

import static de.grobmeier.jjson.internal.codegen.HttpReaderCompiler.*;
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.Assert.*;

public class SpringMvcReaderTest {
    private static final String MODEL = "@GenerateJsonReader public record Item(String id) {}";
    private static final String BODY = "{\"id\":\"é\"}";
    private static final int SIZE = BODY.getBytes(UTF_8).length;

    @Rule public final TemporaryFolder temporary = new TemporaryFolder();

    @Test
    public void ordinaryReadersNeedNoSpringClasses() throws Exception {
        var root = temporary.newFolder().toPath();
        String isolated = location(GenerateJsonReader.class) + File.pathSeparator + location(JsonReadLimits.class);
        compile(root, MODEL, isolated, null);
        assertFalse(Files.exists(root.resolve("example/ItemHttpMessageConverter.java")));
        compile(root, "@SpringMvcReader " + MODEL, isolated, "Spring Web");
    }

    @Test
    public void bothAdaptersCanBeRegeneratedIndependently() throws Exception {
        var root = temporary.newFolder().toPath();
        var converter = root.resolve("example/ItemHttpMessageConverter.java");
        var provider = root.resolve("example/ItemBodyReader.java");
        var reader = root.resolve("example/ItemReader.java");
        compile(root, MODEL, null, null);
        var original = Files.readString(reader);
        String model = "@JakartaRestReader(maxBytes = 1) " + MODEL;
        compile(root, "@SpringMvcReader " + model, null, null);
        assertTrue(Files.readString(converter).contains("MAX_BYTES = 1048576;"));
        assertTrue(Files.readString(provider).contains("MAX_BYTES = 1;"));
        compile(root, "@SpringMvcReader(maxBytes = Integer.MAX_VALUE - 1) " + model, null, null);
        assertTrue(Files.readString(converter).contains("MAX_BYTES = 2147483646;"));
        assertEquals(original, Files.readString(reader));
    }

    @Test
    public void readsOnlyTheSelectedTypeAndJsonAndNeverWrites() throws Exception {
        try (var fixture = converter()) {
            var reader = fixture.reader;
            assertEquals(List.of(MediaType.APPLICATION_JSON), reader.getSupportedMediaTypes());
            assertTrue(reader.canRead(fixture.type, MediaType.parseMediaType("Application/JSON; charset=UTF-8")));
            assertFalse(reader.canRead(String.class, MediaType.APPLICATION_JSON));
            assertFalse(reader.canRead(fixture.type, null));
            for (String media : List.of("text/json", "application/problem+json", "application/*", "*/*",
                    "application/json;charset=UTF-16LE", "application/json;charset=iso-8859-1")) {
                assertFalse(media, reader.canRead(fixture.type, MediaType.parseMediaType(media)));
            }
            assertFalse(reader.canWrite(fixture.type, MediaType.APPLICATION_JSON));
            assertFalse(reader.canWrite(fixture.type, null));
            assertThrows(UnsupportedOperationException.class, () -> reader.write(null, MediaType.APPLICATION_JSON, null));
        }
    }

    @Test
    public void boundsKnownUnknownAndEncodedBodiesAndLeavesStreamsOpen() throws Exception {
        try (var fixture = converter()) {
            for (String encoding : List.of("", HttpHeaders.TRANSFER_ENCODING, HttpHeaders.CONTENT_ENCODING)) {
                fixture.headers.clear();
                if (!encoding.isEmpty()) {
                    fixture.headers.set(encoding, "test");
                    fixture.headers.setContentLength(1);
                }
                assertEquals("Item[id=é]", fixture.read(new ShortReads(BODY)).toString());
                var stream = new ShortReads(BODY + "  ");
                fixture.tooLarge(stream);
                assertEquals(1, stream.available());
                assertFalse(stream.closed);
            }
            fixture.headers.clear();
            fixture.headers.setContentLength(SIZE);
            var exact = new ShortReads(BODY);
            assertEquals("Item[id=é]", fixture.read(exact).toString());
            assertFalse(exact.closed);
            fixture.invalid(new ShortReads(BODY.substring(1)));
            fixture.tooLarge(new ShortReads(BODY + " "));
            fixture.headers.setContentLength(SIZE - 1);
            fixture.invalid(new ShortReads(BODY));
        }
    }

    @Test
    public void checksHeadersBeforeReadingAndHidesInvalidInput() throws Exception {
        try (var fixture = converter()) {
            var failure = new IOException("transport");
            var unreadable = new InputStream() {
                @Override public int read() throws IOException { throw failure; }
            };
            for (String invalid : List.of("", "+1", "-1", "1,1", "3.5", "999999bad")) {
                fixture.headers.set(HttpHeaders.CONTENT_LENGTH, invalid);
                fixture.invalid(unreadable);
            }
            fixture.headers.setContentLength(1);
            fixture.headers.add(HttpHeaders.CONTENT_LENGTH, "1");
            fixture.invalid(unreadable);
            fixture.headers.set(HttpHeaders.CONTENT_LENGTH, "92233720368547758080");
            fixture.tooLarge(unreadable);
            fixture.headers.setContentLength(1);
            assertSame(failure, assertThrows(IOException.class, () -> fixture.read(unreadable)));
            fixture.headers.clear();
            assertSame(failure, assertThrows(IOException.class, () -> fixture.read(unreadable)));
            fixture.invalid(new ShortReads("{}"));
            fixture.invalid(new ShortReads("{"));
        }
    }

    @Test
    public void preservesConstructorExceptions() throws Exception {
        var root = temporary.newFolder().toPath();
        compile(root, """
                @GenerateJsonReader @SpringMvcReader public record Item(String id) {
                    public Item { throw new IllegalArgumentException("constructor"); }
                }
                """, null, null);
        try (var fixture = new Fixture(root)) {
            var failure = assertThrows(IllegalArgumentException.class, () -> fixture.read(new ShortReads(BODY)));
            assertEquals("constructor", failure.getMessage());
        }
    }

    private Fixture converter() throws Exception {
        var root = temporary.newFolder().toPath();
        compile(root, "@SpringMvcReader(maxBytes = " + SIZE + ") " + MODEL, null, null);
        return new Fixture(root);
    }

    private static final class Fixture implements AutoCloseable, HttpInputMessage {
        final URLClassLoader loader;
        final Class<?> type;
        final HttpMessageConverter<Object> reader;
        final HttpHeaders headers = new HttpHeaders();
        InputStream body;

        @SuppressWarnings("unchecked")
        Fixture(Path root) throws Exception {
            loader = new URLClassLoader(new URL[]{root.toUri().toURL()}, getClass().getClassLoader());
            type = loader.loadClass("example.Item");
            reader = (HttpMessageConverter<Object>) loader.loadClass("example.ItemHttpMessageConverter")
                    .getConstructor().newInstance();
        }

        @Override public HttpHeaders getHeaders() { return headers; }
        @Override public InputStream getBody() { return body; }

        Object read(InputStream stream) throws IOException {
            body = stream;
            return reader.read(type, this);
        }

        void invalid(InputStream stream) {
            var error = assertThrows(HttpMessageNotReadableException.class, () -> read(stream));
            assertEquals("Invalid request body.", error.getMessage());
            assertNull(error.getCause());
        }

        void tooLarge(InputStream stream) {
            var error = assertThrows(ResponseStatusException.class, () -> read(stream));
            assertEquals(413, error.getStatusCode().value());
            assertNull(error.getCause());
        }

        @Override public void close() throws IOException { loader.close(); }
    }
}
