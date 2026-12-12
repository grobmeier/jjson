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
package de.grobmeier.jjson.codegen;

import de.grobmeier.jjson.stream.JsonCursor;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import javax.tools.ToolProvider;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

public class SchemaCompilerTest {
    @Rule
    public final TemporaryFolder temporary = new TemporaryFolder();

    @Test
    public void emitsDeterministicJavaSource() throws Exception {
        Path input = schema("""
                {"title":"Example","type":"object","required":["label"],
                 "properties":{"label":{"type":"string","maxLength":5},
                               "items":{"type":"array","items":{"$ref":"#/$defs/Item"}}},
                 "$defs":{"Item":{"title":"Item","type":"object","additionalProperties":false}}}
                """);
        String source = ReaderSource.emit(SchemaCompiler.compile(input, "example.generated", "Reader"));
        assertEquals(source, ReaderSource.emit(SchemaCompiler.compile(input, "example.generated", "Reader")));
        Path file = temporary.newFile("Reader.java").toPath();
        Files.writeString(file, source);
        Path runtime = Path.of(JsonCursor.class.getProtectionDomain().getCodeSource().getLocation().toURI());
        Path classes = temporary.newFolder("classes").toPath();
        int compileResult = ToolProvider.getSystemJavaCompiler().run(null, null, null,
                "--release", "17", "-cp", runtime.toString(), "-d", classes.toString(), file.toString());
        assertEquals(0, compileResult);
        assertTrue(Files.isRegularFile(classes.resolve("example/generated/Reader.class")));
    }

    @Test
    public void rejectsUnsupportedKeywordsAndReferences() throws Exception {
        rejected("{\"title\":\"Example\",\"type\":\"object\",\"oneOf\":[]}", "unsupported keyword 'oneOf'");
        rejected("{\"$ref\":\"https://example.org/schema\"}", "local $defs reference");
        rejected("{\"$ref\":\"#/$defs/Missing\"}", "unresolved or unsupported reference");
        rejected("{\"$ref\":\"#/$defs/Node\",\"$defs\":{\"Node\":{\"$ref\":\"#/$defs/Node\"}}}",
                "recursive reference");
        rejected("{\"title\":\"Example\",\"type\":\"object\",\"required\":[\"unknown\"]}", "declared properties");
        rejected("{\"title\":\"Example\",\"type\":\"object\",\"properties\":{\"x\":{\"type\":\"string\",\"maxLength\":-1}}}",
                "non-negative Java integer");
    }

    @Test
    public void rejectsInvalidSchemaJsonAndJavaNames() throws Exception {
        Path input = schema("{\"title\":\"One\",\"title\":\"Two\",\"type\":\"object\"}");
        assertThrows(IOException.class, () -> SchemaCompiler.compile(input, "example", "Reader"));
        Path valid = schema("{\"title\":\"Example\",\"type\":\"object\"}");
        assertThrows(IllegalArgumentException.class, () -> SchemaCompiler.compile(valid, "../example", "Reader"));
        assertThrows(IllegalArgumentException.class, () -> SchemaCompiler.compile(valid, "example", "class"));
    }

    private void rejected(String json, String expected) throws Exception {
        Path file = schema(json);
        var failure = assertThrows(IllegalArgumentException.class, () -> SchemaCompiler.compile(file, "example", "Reader"));
        assertTrue(failure.getMessage(), failure.getMessage().contains(expected));
    }

    private Path schema(String json) throws IOException {
        return Files.writeString(Files.createTempFile(temporary.getRoot().toPath(), "schema", ".json"), json);
    }
}
