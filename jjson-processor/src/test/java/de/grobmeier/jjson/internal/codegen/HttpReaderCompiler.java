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

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import javax.tools.DiagnosticCollector;
import javax.tools.JavaFileObject;
import javax.tools.ToolProvider;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.Assert.*;

final class HttpReaderCompiler {
    private static final String PACKAGE = "package example;\nimport de.grobmeier.jjson.annotation.*;\n";

    private HttpReaderCompiler() {}

    static final class ShortReads extends ByteArrayInputStream {
        boolean closed;
        ShortReads(String body) { super(body.getBytes(UTF_8)); }
        @Override public int read(byte[] b, int off, int len) {
            return super.read(b, off, Math.min(len, 2));
        }
        @Override public void close() { closed = true; }
    }

    static String location(Class<?> type) throws Exception {
        return Path.of(type.getProtectionDomain().getCodeSource().getLocation().toURI()).toString();
    }

    static String compile(Path root, String model, String classpath, String error) throws IOException {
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
            return messages;
        }
    }
}
