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

import de.grobmeier.jjson.annotation.JsonName;
import de.grobmeier.jjson.annotation.JsonNullable;
import de.grobmeier.jjson.annotation.JsonOptional;
import de.grobmeier.jjson.stream.JsonReadException;
import de.grobmeier.jjson.stream.JsonReadLimits;
import java.io.IOException;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import javax.tools.Diagnostic;
import javax.tools.DiagnosticCollector;
import javax.tools.JavaFileObject;
import javax.tools.ToolProvider;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import static org.junit.Assert.*;

public class RecordReaderProcessorTest {
    @Rule public final TemporaryFolder temporary = new TemporaryFolder();

    @Test
    public void rejectsInvalidDeclarations() throws IOException {
        for (String declaration : List.of("public class Item {}", "record Item() {}",
                "public record Item<T>(T value) {}", "public interface Item {}")) {
            reject("package example;", "@GenerateJsonReader " + declaration, "public, top-level", 3);
        }
        reject("", "@GenerateJsonReader public record Item() {}", "named package", 3);
        reject("package example;", "public class Item { @GenerateJsonReader public record Nested() {} }",
                "top-level", 3);
    }

    @Test
    public void reportsTheComponentLine() throws IOException {
        for (String type : List.of("short", "double", "String[]", "java.util.Set<Long>", "java.util.ArrayList<Long>")) {
            rejectComponent(type + " value", "Unsupported component type");
        }
        rejectComponent("@JsonName(\"\") String value", "nonempty JSON name");
        rejectComponent("@JsonName(\"name\") String other", "Duplicate JSON name");
        reject("package example;", """
                @GenerateJsonReader public record Item(@JsonName("ref") String name,
                    @JsonName("ref") String value) {}
                """, "Duplicate JSON name", 4);
        reject("package example;", "public record Item(@JsonName(\"ref\") String name) {}",
                "Add @GenerateJsonReader", 3);
    }

    @Test
    public void rejectsMissingOrNullPrimitivesAndUnattachedAnnotations() throws IOException {
        for (String annotation : List.of("@JsonOptional", "@JsonNullable", "@JsonOptional @JsonNullable")) {
            rejectComponent(annotation + " int count", "Use Integer");
            rejectComponent(annotation + " long count", "Use Long");
            rejectComponent(annotation + " boolean active", "Use Boolean");
            reject("package example;", "public record Item(" + annotation + " String label) {}",
                    "Add @GenerateJsonReader", 3);
        }
    }

    @Test
    public void rejectsUnsupportedPresenceTypes() throws IOException {
        String field = "de.grobmeier.jjson.stream.JsonField";
        for (String type : List.of(field, field + "<?>", field + "<? extends String>")) {
            rejectComponent(type + " label", "concrete JsonField<T>");
        }
        rejectComponent(field + "<" + field + "<String>> label", "only as the outer type");
        rejectComponent("java.util.List<" + field + "<String>> labels", "only as the outer type");
        rejectComponent(field + "<java.util.List<" + field + "<String>>> labels", "only as the outer type");
        rejectComponent(field + "<Short> count", "Unsupported component type");
        rejectComponent("java.util.Optional<String> label", "Unsupported component type");
        rejectComponent("@JsonNullable " + field + "<Item> next", "Recursive record reference");
    }

    @Test
    public void rejectsUnsupportedListItems() throws IOException {
        for (String type : List.of("java.util.List", "java.util.List<java.util.List<String>>")) {
            rejectComponent(type + " items", "Use List<T>");
        }
        for (String item : List.of("?", "? extends String", "Short", "String[]", "java.util.Set<Long>")) {
            rejectComponent("java.util.List<" + item + "> items", "Unsupported component type");
        }
    }

    @Test
    public void rejectsCyclesAtTheClosingEdge() throws IOException {
        rejectComponent("Item next", "Recursive record reference");
        reject("package example;", """
                @GenerateJsonReader public record Item(java.util.List<Child> children) {
                    public record Child(java.util.List<Item> parents) {}
                }
                """, "Recursive record reference", 4);
    }

    public record BinaryChild(@JsonName("bom-ref") String reference, @JsonOptional String version,
            @JsonNullable String description) {}

    @Test
    public void readsComponentRulesFromCompiledChildren() throws Exception {
        var root = temporary.newFolder().toPath();
        var input = root.resolve("Item.java");
        Files.writeString(input, """
                package example;
                import de.grobmeier.jjson.annotation.GenerateJsonReader;
                @GenerateJsonReader public record Item(%s child) {}
                """.formatted(BinaryChild.class.getCanonicalName()));
        var compiler = ToolProvider.getSystemJavaCompiler();
        try (var files = compiler.getStandardFileManager(null, Locale.ROOT, null)) {
            var task = compiler.getTask(null, files, null,
                    List.of("--release", "17", "-d", root.toString()), null, files.getJavaFileObjects(input));
            task.setProcessors(List.of(new RecordReaderProcessor()));
            assertTrue(task.call());
        }
        try (var loader = new URLClassLoader(new URL[]{root.toUri().toURL()}, getClass().getClassLoader())) {
            var read = loader.loadClass("example.ItemReader").getMethod("read", byte[].class);
            var inputBytes = """
                    {"child":{"bom-ref":"c1","description":null}}
                    """.getBytes(java.nio.charset.StandardCharsets.UTF_8);
            var item = read.invoke(null, inputBytes);
            assertEquals(new BinaryChild("c1", null, null), item.getClass().getMethod("child").invoke(item));
            assertEquals(0, item.getClass().getDeclaredAnnotations().length);
        }
        for (var component : BinaryChild.class.getRecordComponents()) {
            assertEquals(0, component.getDeclaredAnnotations().length);
        }
    }

    @Test
    public void readsBoxedIntegersWithoutChangingLongSemantics() throws Exception {
        Path root = temporary.newFolder().toPath();
        Path input = root.resolve("Item.java");
        Files.writeString(input, """
                package example;
                import de.grobmeier.jjson.annotation.*;
                import de.grobmeier.jjson.stream.JsonField;
                @GenerateJsonReader public record Item(
                        @JsonOptional @JsonNullable Integer month,
                        @JsonOptional java.util.List<Integer> days,
                        @JsonOptional @JsonNullable JsonField<Integer> count,
                        @JsonOptional Long legacy) {}
                """);
        var compiler = ToolProvider.getSystemJavaCompiler();
        try (var files = compiler.getStandardFileManager(null, Locale.ROOT, null)) {
            var task = compiler.getTask(null, files, null,
                    List.of("--release", "17", "-d", root.toString()), null, files.getJavaFileObjects(input));
            task.setProcessors(List.of(new RecordReaderProcessor()));
            assertTrue(task.call());
        }
        try (var loader = new URLClassLoader(new URL[]{root.toUri().toURL()}, getClass().getClassLoader())) {
            var read = loader.loadClass("example.ItemReader").getMethod("read", byte[].class);
            var item = read.invoke(null, """
                    {"month":2,"days":[1,2],"count":null,"legacy":2.0}
                    """.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            var type = item.getClass();
            assertEquals(2, type.getMethod("month").invoke(item));
            assertEquals(List.of(1, 2), type.getMethod("days").invoke(item));
            assertEquals(2L, type.getMethod("legacy").invoke(item));
            assertEquals(new de.grobmeier.jjson.stream.JsonField<>(true, null), type.getMethod("count").invoke(item));
            assertEquals(read.invoke(null, "{}".getBytes(java.nio.charset.StandardCharsets.UTF_8)),
                    read.invoke(null, "{\"month\":null}".getBytes(java.nio.charset.StandardCharsets.UTF_8)));
            for (var test : List.of(
                    List.of("{\"month\":2e0}", "TYPE", "/month"),
                    List.of("{\"days\":[1,2.0]}", "TYPE", "/days/1"),
                    List.of("{\"count\":2147483648}", "INTEGER_RANGE", "/count"),
                    List.of("{\"month\":-2147483649}", "INTEGER_RANGE", "/month"))) {
                var cause = assertThrows(java.lang.reflect.InvocationTargetException.class,
                        () -> read.invoke(null, test.get(0).getBytes(java.nio.charset.StandardCharsets.UTF_8)));
                var error = (JsonReadException) cause.getCause();
                assertEquals(test.get(1), error.getCode().name());
                assertEquals(test.get(2), error.getPointer());
            }
        }
    }

    @Test
    public void requiresAccessibleRecords() throws IOException {
        reject("package example;", """
                @GenerateJsonReader public record Item(Child child) {
                    private record Child(long id) {}
                }
                """, "public child record", 3);
        reject("package example;", """
                @GenerateJsonReader public record Item(Group.Child child) {
                    private class Group { public record Child(long id) {} }
                }
                """, "public enclosing types", 3);
        reject("package example;", """
                @GenerateJsonReader public record Item(Child<String> child) {
                    public record Child<T>(T value) {}
                }
                """, "non-generic child record", 3);
    }

    @Test
    public void checksTheLongestPathEvenWhenTheLeafWasAlreadyResolved() throws IOException {
        int maximum = JsonReadLimits.DEFAULT.maxDepth();
        var declaration = new StringBuilder("""
                @GenerateJsonReader public record Item(Leaf first, Node0 next) {
                    public record Leaf(String id) {}
                """);
        // Root + (maximum - 2) intermediate records + the shared leaf.
        for (int i = 0; i < maximum - 3; i++) {
            declaration.append("public record Node").append(i).append("(Node").append(i + 1).append(" next) {}\n");
        }
        declaration.append("public record Node").append(maximum - 3).append("(de.grobmeier.jjson.stream.JsonField<Leaf> last) {}\n}");
        var root = temporary.newFolder().toPath();
        var input = root.resolve("Item.java");
        Files.writeString(input, "package example;\nimport de.grobmeier.jjson.annotation.*;\n" + declaration);
        var compiler = ToolProvider.getSystemJavaCompiler();
        try (var files = compiler.getStandardFileManager(null, Locale.ROOT, null)) {
            var task = compiler.getTask(null, files, null,
                    List.of("--release", "17", "-proc:only", "-s", root.toString()),
                    null, files.getJavaFileObjects(input));
            task.setProcessors(List.of(new RecordReaderProcessor()));
            assertTrue(task.call());
        }
        assertTrue(Files.exists(root.resolve("example/ItemReader.java")));
        reject("package example;", declaration.toString().replace("<Leaf> last", "<java.util.List<Leaf>> last"),
                "exceeds " + maximum + " containers", maximum + 2);
    }

    @Test
    public void rejectsInvalidSpringDeclarationsBeforeWritingAnyOutput() throws IOException {
        reject("package example;", "@SpringMvcReader public record Item(String name) {}", "@GenerateJsonReader", 3);
        reject("package example;", "@GenerateJsonReader @SpringMvcReader public class Item {}", "top-level", 3);
        for (String size : List.of("-1", "0", "Integer.MAX_VALUE")) {
            reject("package example;", "@SpringMvcReader(maxBytes = " + size
                    + ") @GenerateJsonReader public record Item(String name) {}", "maxBytes", 3);
        }
        reject("package example;", """
                @GenerateJsonReader @SpringMvcReader public record Item(String name) {}
                class ItemHttpMessageConverter {}
                """, "example.ItemHttpMessageConverter", 3);
        var root = temporary.newFolder().toPath();
        var output = Files.createDirectories(root.resolve("example")).resolve("ItemHttpMessageConverter.java");
        var handwritten = "package example; public class ItemHttpMessageConverter {}";
        Files.writeString(output, handwritten);
        reject(root, "package example;", "@GenerateJsonReader @JakartaRestReader @SpringMvcReader "
                + "public record Item(String name) {}", "already exists", 3);
        assertEquals(handwritten, Files.readString(output));
        assertFalse(Files.exists(output.resolveSibling("ItemReader.java")));
        assertFalse(Files.exists(output.resolveSibling("ItemBodyReader.java")));
    }

    @Test
    public void rejectsInvalidRestProviderDeclarationsBeforeWritingTheReader() throws IOException {
        reject("package example;", "@JakartaRestReader public record Item(String name) {}",
                "@GenerateJsonReader", 3);
        for (String size : List.of("-1", "0", "Integer.MAX_VALUE")) {
            reject("package example;", "@JakartaRestReader(maxBytes = " + size
                    + ") @GenerateJsonReader public record Item(String name) {}", "maxBytes", 3);
        }
        reject("package example;", """
                @GenerateJsonReader @JakartaRestReader public record Item(String name) {}
                class ItemBodyReader {}
                """, "example.ItemBodyReader", 3);
        var root = temporary.newFolder().toPath();
        var output = Files.createDirectories(root.resolve("example")).resolve("ItemBodyReader.java");
        var handwritten = "package example; public class ItemBodyReader {}";
        Files.writeString(output, handwritten);
        reject(root, "package example;", "@GenerateJsonReader @JakartaRestReader public record Item(String name) {}",
                "already exists", 3);
        assertEquals(handwritten, Files.readString(output));
        assertFalse(Files.exists(output.resolveSibling("ItemReader.java")));
    }

    @Test
    public void preservesAnExistingReader() throws IOException {
        reject("package example;", """
                @GenerateJsonReader public record Item(String name) {}
                class ItemReader {}
                """, "already exists", 3);
    }

    @Test
    public void preservesAHandwrittenSourceInTheOutputDirectory() throws IOException {
        var root = temporary.newFolder().toPath();
        var output = Files.createDirectories(root.resolve("example")).resolve("ItemReader.java");
        var handwritten = "package example; public class ItemReader {}";
        Files.writeString(output, handwritten);
        reject(root, "package example;", "@GenerateJsonReader public record Item(String name) {}",
                "already exists", 3);
        assertEquals(handwritten, Files.readString(output));
    }

    private void rejectComponent(String component, String expected) throws IOException {
        reject("package example;", "@GenerateJsonReader public record Item(String name,\n"
                + component + ") {}", expected, 4);
    }

    private void reject(String pkg, String declaration, String expected, long line) throws IOException {
        var root = temporary.newFolder().toPath();
        reject(root, pkg, declaration, expected, line);
        assertFalse(Files.exists(root.resolve("example/ItemReader.java")));
    }

    private void reject(Path root, String pkg, String declaration, String expected, long line) throws IOException {
        var input = root.resolve("Item.java");
        var source = pkg + "\nimport de.grobmeier.jjson.annotation.*;\n" + declaration;
        Files.writeString(input, source);
        var compiler = ToolProvider.getSystemJavaCompiler();
        var diagnostics = new DiagnosticCollector<JavaFileObject>();
        try (var files = compiler.getStandardFileManager(diagnostics, Locale.ROOT, null)) {
            var task = compiler.getTask(null, files, diagnostics,
                    List.of("--release", "17", "-proc:only", "-s", root.toString()),
                    null, files.getJavaFileObjects(input));
            task.setProcessors(List.of(new RecordReaderProcessor()));
            assertFalse(source, task.call());
        }
        assertTrue(diagnostics.getDiagnostics().toString(), diagnostics.getDiagnostics().stream()
                .anyMatch(d -> d.getKind() == Diagnostic.Kind.ERROR && d.getLineNumber() == line
                        && d.getMessage(Locale.ROOT).contains(expected)));
        assertEquals(source, Files.readString(input));
    }
}
