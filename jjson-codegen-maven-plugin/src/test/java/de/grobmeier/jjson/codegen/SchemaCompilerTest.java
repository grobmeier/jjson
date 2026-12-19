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
import de.grobmeier.jjson.stream.JsonField;
import de.grobmeier.jjson.stream.JsonReadException;
import java.io.IOException;
import java.lang.reflect.InvocationTargetException;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.StringJoiner;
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
        compile(source);
    }

    @Test
    public void readsNullableRootThroughLocalReference() throws Exception {
        Path input = schema("""
                {"$ref":"#/$defs/Item","$defs":{"Item":{
                  "title":"Item","type":["object","null"],"required":["name"],
                  "properties":{"name":{"type":"string"}}}}}
                """);
        Path classes = compile(ReaderSource.emit(SchemaCompiler.compile(input, "example.generated", "Reader")));
        try (var loader = new URLClassLoader(new URL[] { classes.toUri().toURL() }, getClass().getClassLoader())) {
            var read = loader.loadClass("example.generated.Reader").getMethod("read", byte[].class);
            assertEquals(null, read.invoke(null, "null".getBytes(StandardCharsets.UTF_8)));
            var missing = assertThrows(InvocationTargetException.class,
                    () -> read.invoke(null, "{}".getBytes(StandardCharsets.UTF_8)));
            assertEquals("/name", ((JsonReadException) missing.getCause()).getPointer());
        }
    }

    private Path compile(String source) throws Exception {
        Path file = temporary.newFile("Reader.java").toPath();
        Files.writeString(file, source);
        Path runtime = Path.of(JsonCursor.class.getProtectionDomain().getCodeSource().getLocation().toURI());
        Path classes = temporary.newFolder("classes").toPath();
        int compileResult = ToolProvider.getSystemJavaCompiler().run(null, null, null,
                "--release", "17", "-cp", runtime.toString(), "-d", classes.toString(), file.toString());
        assertEquals(0, compileResult);
        assertTrue(Files.isRegularFile(classes.resolve("example/generated/Reader.class")));
        return classes;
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

    @Test
    public void checksKeysAndMasksAcrossWordBoundaries() throws Exception {
        var fields = new StringJoiner(",");
        for (int i = 1; i <= 65; i++) {
            fields.add("\"v" + i + "\":{\"type\":\"integer\"}");
        }
        Path input = schema("""
                {"title":"Wide","type":"object","required":["v1","v31","v32","v64","v65"],
                 "properties":{%s,"nested":{"title":"Nested","type":"object",
                 "properties":{"v1":{"type":"boolean"}}}}}
                """.formatted(fields));
        Path classes = compile(ReaderSource.emit(SchemaCompiler.compile(input, "example.generated", "Reader")));
        try (var loader = new URLClassLoader(new URL[] { classes.toUri().toURL() }, getClass().getClassLoader())) {
            var read = loader.loadClass("example.generated.Reader").getMethod("read", byte[].class);
            String prefix = "{\"v64\":64,\"v31\":31,\"v32\":32,\"v1\":1,\"nested\":{\"v1\":true}";
            Object value = read.invoke(null, (prefix + ",\"v65\":65}").getBytes(StandardCharsets.UTF_8));
            for (int i : new int[] {1, 31, 32, 64, 65}) {
                assertEquals((long) i, value.getClass().getMethod("v" + i).invoke(value));
            }
            var missing = assertThrows(InvocationTargetException.class,
                    () -> read.invoke(null, (prefix + "}").getBytes(StandardCharsets.UTF_8)));
            assertTrue(missing.getCause() instanceof JsonReadException);
            assertTrue(missing.getCause().getMessage().contains("Missing required member v65"));
            var repeated = assertThrows(InvocationTargetException.class,
                    () -> read.invoke(null, (prefix + ",\"v65\":65,\"v65\":66}").getBytes(StandardCharsets.UTF_8)));
            assertTrue(repeated.getCause() instanceof JsonReadException);
            assertTrue(repeated.getCause().getMessage().contains("Duplicate projected member"));
        }
    }

    @Test
    public void tracksPresenceAcrossMaskBoundaries() throws Exception {
        var fields = new StringJoiner(",");
        for (int i = 1; i <= 66; i++) {
            fields.add("\"v" + i + "\":{\"type\":[\"integer\",\"null\"],\"x-java-presence\":true}");
        }
        Path input = schema("""
                {"title":"JsonField","type":"object","properties":{%s}}
                """.formatted(fields));
        Path classes = compile(ReaderSource.emit(SchemaCompiler.compile(input, "example.generated", "Reader")));
        try (var loader = new URLClassLoader(new URL[] { classes.toUri().toURL() }, getClass().getClassLoader())) {
            var read = loader.loadClass("example.generated.Reader").getMethod("read", byte[].class);
            Object value = read.invoke(null, "{\"v2\":2,\"v64\":null,\"v65\":0}".getBytes(StandardCharsets.UTF_8));
            var type = value.getClass();
            assertEquals(new JsonField<>(false, null), type.getMethod("v1").invoke(value));
            assertEquals(new JsonField<>(true, null), type.getMethod("v64").invoke(value));
            assertEquals(new JsonField<>(true, 0L), type.getMethod("v65").invoke(value));
            assertEquals(new JsonField<>(false, null), type.getMethod("v66").invoke(value));
        }
    }

    @Test
    public void enforcesRecordWidthPerObject() throws Exception {
        var fields = new StringJoiner(",");
        for (int i = 0; i < 254; i++) {
            fields.add("\"property" + i + "\":{\"type\":\"string\"}");
        }
        String contract = """
                {"title":"Example","type":"object","properties":{%s}}
                """;
        var compiled = SchemaCompiler.compile(schema(contract.formatted(fields)), "example.generated", "Reader");
        compile(ReaderSource.emit(compiled));
        fields.add("\"extra\":{\"type\":\"boolean\"}");
        rejected(contract.formatted(fields), "254 components");
    }

    @Test
    public void rejectsAmbiguousNamesAndUnsupportedShapes() throws Exception {
        rejected("""
                {"title":"Example","type":"object","properties":{
                  "bom-ref":{"type":"string","x-java-name":"bomRef"},"bomRef":{"type":"boolean"}}}
                """, "reuses Java component");
        rejected("""
                {"title":"Example","type":"object","properties":{"a":{"type":"string","x-java-name":"class"}}}
                """, "Java identifier");
        rejected("""
                {"title":"Example","type":"object","properties":{
                  "items":{"type":"array","items":{"type":"array","items":{"type":"integer"}}}}}
                """, "arrays of arrays");
        rejected("""
                {"title":"Example","type":"object","properties":{"price":{"type":"number","multipleOf":2}}}
                """, "unsupported keyword");
    }

    @Test
    public void rejectsUnsupportedRoots() throws Exception {
        rejected("{\"type\":\"integer\"}", "root type");
        rejected("""
                {"type":"array","items":{"type":"array","items":{"type":"boolean"}}}
                """, "arrays of arrays");
    }

    @Test
    public void rejectsInvalidPresenceFlags() throws Exception {
        rejected("""
                {"type":"object","title":"Example","x-java-presence":false}
                """, "x-java-presence");
        rejected("""
                {"type":"array","items":{"type":"string","x-java-presence":true}}
                """, "x-java-presence");
        for (String flag : new String[] {"null", "1", "\"true\""}) {
            rejected("""
                    {"type":"object","title":"Example","properties":{
                      "name":{"type":"string","x-java-presence":%s}}}
                    """.formatted(flag), "$.name.x-java-presence must be a boolean");
        }
    }

    @Test
    public void rejectsUnsupportedMapDeclarations() throws Exception {
        String dictionary = """
                {"type":"object","additionalProperties":%s}
                """;
        for (String item : new String[] {
                "{\"type\":\"array\",\"items\":{\"type\":\"string\"}}",
                "{\"type\":\"object\",\"additionalProperties\":{\"type\":\"integer\"}}"}) {
            rejected(dictionary.formatted(item), "$.additionalProperties must describe a scalar or record");
        }
        rejected(dictionary.formatted("{\"type\":\"string\",\"x-java-presence\":true}"), "x-java-presence");
        rejected(dictionary.formatted("{\"type\":\"integer\",\"maximum\":\"3\"}"), "$.additionalProperties");
        rejected(dictionary.formatted("null"), "additionalProperties");
        rejected("""
                {"type":"object","additionalProperties":{"type":"boolean"},"title":42}
                """, "title must be a string");
        rejected("""
                {"type":"object","properties":{"name":{"type":"string"}},"additionalProperties":{"type":"string"}}
                """, "unsupported keyword 'properties'");
        rejected("""
                {"type":"object","required":["id"],"additionalProperties":{"type":"integer"}}
                """, "unsupported keyword 'required'");
        rejected("""
                {"type":"object","additionalProperties":{"type":"integer"},"maxProperties":5}
                """, "unsupported keyword 'maxProperties'");
    }

    @Test
    public void rejectsInvalidBoundsAtGenerationTime() throws Exception {
        String template = """
                {"title":"Doc","type":"object","properties":{"field":{%s}}}
                """;
        for (String definition : new String[] {
                "\"type\":\"string\",\"minLength\":-1",
                "\"type\":\"string\",\"minLength\":3,\"maxLength\":2",
                "\"type\":\"array\",\"items\":{\"type\":\"boolean\"},\"maxItems\":1.5",
                "\"type\":\"array\",\"items\":{\"type\":\"integer\"},\"minItems\":2,\"maxItems\":1",
                "\"type\":\"number\",\"minimum\":\"0\"",
                "\"type\":\"number\",\"minimum\":1,\"exclusiveMaximum\":1",
                "\"type\":\"integer\",\"exclusiveMinimum\":1,\"exclusiveMaximum\":2",
                "\"type\":\"integer\",\"minimum\":9223372036854775808",
                "\"type\":\"boolean\",\"maximum\":1",
                "\"type\":\"number\",\"minLength\":1"}) {
            rejected(template.formatted(definition), "$.field");
        }
    }

    @Test
    public void rejectsInvalidScalarRestrictionsAtGenerationTime() throws Exception {
        String template = """
                {"title":"Doc","type":"object","properties":{"field":{%s}}}
                """;
        for (String definition : new String[] {
                "\"type\":\"string\",\"enum\":[]",
                "\"type\":\"string\",\"enum\":\"value\"",
                "\"type\":\"string\",\"enum\":[\"a\",\"\\u0061\"]",
                "\"type\":\"number\",\"enum\":[1.00,1e0]",
                "\"type\":\"number\",\"enum\":[-0,0.000]",
                "\"type\":\"integer\",\"enum\":[1.0,1]",
                "\"type\":\"integer\",\"const\":1.2",
                "\"type\":\"integer\",\"enum\":[9223372036854775808]",
                "\"type\":\"boolean\",\"enum\":[true,1]",
                "\"type\":\"boolean\",\"const\":null",
                "\"type\":[\"boolean\",\"null\"],\"enum\":[null,null]",
                "\"type\":\"string\",\"const\":\"other\",\"enum\":[\"only\"]",
                "\"type\":\"string\",\"minLength\":2,\"const\":\"😀\"",
                "\"type\":\"number\",\"minimum\":1,\"enum\":[0,-1]",
                "\"type\":\"integer\",\"exclusiveMaximum\":1,\"const\":1",
                "\"type\":\"array\",\"items\":{\"type\":\"string\"},\"enum\":[[]]",
                "\"type\":\"object\",\"title\":\"Part\",\"const\":{}"}) {
            rejected(template.formatted(definition), "$.field");
        }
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
