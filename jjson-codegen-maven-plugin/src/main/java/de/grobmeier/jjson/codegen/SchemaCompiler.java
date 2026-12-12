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

import java.io.IOException;
import java.math.BigInteger;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import javax.lang.model.SourceVersion;

final class SchemaCompiler {
    private static final String DIALECT = "https://json-schema.org/draft/2020-12/schema";
    private static final String LOCAL_REFERENCE = "#/$defs/";
    private static final Pattern IDENTIFIER = Pattern.compile("[A-Za-z][A-Za-z0-9_]*");
    private static final Set<String> RESERVED_NAMES = Set.of(
            "JsonCursor", "String", "Object", "Class", "Record", "List", "ArrayList", "Byte",
            "clone", "finalize", "getClass", "hashCode", "notify", "notifyAll", "toString", "wait");

    enum Kind { OBJECT, ARRAY, STRING }

    record Value(Kind kind, String objectName, boolean nullable, Integer maxLength) {
        String javaType() {
            return switch (kind) {
                case STRING -> "String";
                case ARRAY -> "List<" + objectName + ">";
                case OBJECT -> objectName;
            };
        }

        String readerMethod() {
            return switch (kind) {
                case STRING -> nullable ? "readStringOrNull" : "readString";
                case ARRAY -> "read" + objectName + "Array" + (nullable ? "OrNull" : "");
                case OBJECT -> "read" + objectName;
            };
        }
    }

    record Shape(String name, Map<String, Value> properties, List<String> required, boolean allowExtra) {}
    record Contract(String packageName, String readerName, String root, Map<String, Shape> objects,
            Map<String, Value> arrays, Map<String, Integer> members) {}

    private final Map<String, Object> definitions;
    private final String readerName;
    private final Map<String, Shape> objects = new LinkedHashMap<>();
    private final Map<String, Value> arrays = new LinkedHashMap<>();
    private final Map<String, Value> references = new HashMap<>();
    private final Set<String> resolving = new HashSet<>();

    private SchemaCompiler(Map<String, Object> definitions, String readerName) {
        this.definitions = definitions;
        this.readerName = readerName;
    }

    static Contract compile(Path file, String packageName, String readerName) throws IOException {
        if (packageName == null || !SourceVersion.isName(packageName, SourceVersion.RELEASE_17)) {
            throw new IllegalArgumentException("Expected a Java package name");
        }
        javaName(readerName, "readerClass", true);
        Map<String, Object> schema = object(SchemaDocument.read(file), "$");
        if (!DIALECT.equals(schema.getOrDefault("$schema", DIALECT))) {
            throw new IllegalArgumentException("Expected the JSON Schema 2020-12 dialect");
        }
        var definitions = object(schema.getOrDefault("$defs", Map.of()), "$defs");
        var compiler = new SchemaCompiler(definitions, readerName);
        schema.remove("$schema");
        schema.remove("$defs");
        return compiler.compileRoot(schema, packageName);
    }

    private Contract compileRoot(Map<String, Object> schema, String packageName) {
        Value root = compileValue(schema, "$");
        if (root.kind() != Kind.OBJECT) {
            throw new IllegalArgumentException("The root type must be object");
        }
        for (String name : definitions.keySet()) {
            compileReference(LOCAL_REFERENCE + name, "$defs");
        }

        var members = new LinkedHashMap<String, Integer>();
        for (Shape shape : objects.values()) {
            String method = "read" + shape.name();
            if (arrays.containsKey(method)) {
                throw new IllegalArgumentException("Schema creates duplicate reader method " + method);
            }
            for (String name : shape.properties().keySet()) {
                members.putIfAbsent(name, members.size());
            }
        }
        if (members.size() > 31) {
            throw new IllegalArgumentException("The reader supports at most 31 distinct projected fields");
        }
        return new Contract(packageName, readerName, root.objectName(), objects, arrays, members);
    }

    private Value compileReference(Object value, String location) {
        if (!(value instanceof String ref) || !ref.startsWith(LOCAL_REFERENCE)) {
            throw new IllegalArgumentException(location + " requires a local $defs reference");
        }
        String key = ref.substring(LOCAL_REFERENCE.length());
        if (!definitions.containsKey(key) || key.indexOf('/') >= 0 || key.indexOf('~') >= 0) {
            throw new IllegalArgumentException(location + " has an unresolved or unsupported reference");
        }
        Value existing = references.get(key);
        if (existing != null) {
            return existing;
        }
        if (!resolving.add(key)) {
            throw new IllegalArgumentException(location + " uses a recursive reference");
        }
        // A chain of references can be deeper than the JSON syntax of the schema.
        if (resolving.size() > 64) {
            throw new IllegalArgumentException(location + " exceeds the reference depth limit");
        }
        Value resolved = compileValue(object(definitions.get(key), ref), ref);
        if (resolved.kind() != Kind.OBJECT) {
            throw new IllegalArgumentException(ref + " must define an object");
        }
        resolving.remove(key);
        references.put(key, resolved);
        return resolved;
    }

    private Value compileValue(Map<String, Object> schema, String location) {
        if (schema.containsKey("$ref")) {
            validateKeywords(schema, location, "$ref");
            return compileReference(schema.get("$ref"), location);
        }
        Object type = schema.get("type");
        boolean nullable = type instanceof List<?> list && list.size() == 2 && list.contains("null");
        if (nullable) {
            List<?> list = (List<?>) type;
            type = "null".equals(list.get(0)) ? list.get(1) : list.get(0);
        }
        if ("string".equals(type)) {
            validateKeywords(schema, location, "type", "maxLength");
            return new Value(Kind.STRING, "", nullable, stringLimit(schema, location));
        }
        if ("array".equals(type)) {
            validateKeywords(schema, location, "type", "items");
            String itemLocation = location + ".items";
            Value item = compileValue(object(schema.get("items"), itemLocation), itemLocation);
            if (item.kind() != Kind.OBJECT) {
                throw new IllegalArgumentException(location + " supports only arrays of objects");
            }
            Value array = new Value(Kind.ARRAY, item.objectName(), nullable, null);
            arrays.putIfAbsent(array.readerMethod(), array);
            return array;
        }
        if ("object".equals(type) && !nullable) {
            return compileObject(schema, location);
        }
        throw new IllegalArgumentException(location + " uses an unsupported type");
    }

    private Value compileObject(Map<String, Object> schema, String location) {
        validateKeywords(schema, location, "type", "title", "properties", "required", "additionalProperties");
        String name = javaName(schema.get("title"), location + ".title", true);
        if (name.equals(readerName) || objects.containsKey(name)) {
            throw new IllegalArgumentException(location + " reuses Java type " + name);
        }
        // Reserve the name while checking nested declarations.
        objects.put(name, null);
        Map<String, Object> properties = object(schema.getOrDefault("properties", Map.of()), location + ".properties");
        List<String> required = requiredNames(schema.getOrDefault("required", List.of()), properties, location);
        if (!(schema.getOrDefault("additionalProperties", true) instanceof Boolean allowExtra)) {
            throw new IllegalArgumentException(location + ".additionalProperties must be a boolean");
        }
        var fields = new LinkedHashMap<String, Value>();
        for (var entry : properties.entrySet()) {
            String property = entry.getKey();
            String path = location + "." + property;
            javaName(property, path, false);
            fields.put(property, compileValue(object(entry.getValue(), path), path));
        }
        objects.put(name, new Shape(name, fields, required, allowExtra));
        return new Value(Kind.OBJECT, name, false, null);
    }

    private static List<String> requiredNames(Object value, Map<String, Object> fields, String location) {
        var result = new ArrayList<String>();
        var names = new HashSet<String>();
        if (value instanceof List<?> list) {
            for (Object item : list) {
                if (!(item instanceof String key) || !fields.containsKey(key) || !names.add(key)) {
                    break;
                }
                result.add(key);
            }
            if (result.size() == list.size()) {
                return result;
            }
        }
        throw new IllegalArgumentException(location + ".required must list distinct declared properties");
    }

    private static Integer stringLimit(Map<String, Object> schema, String location) {
        if (!schema.containsKey("maxLength")) {
            return null;
        }
        if (!(schema.get("maxLength") instanceof BigInteger bound) || bound.signum() < 0 || bound.bitLength() > 31) {
            throw new IllegalArgumentException(location + ".maxLength must be a non-negative Java integer");
        }
        return bound.intValue();
    }

    private static void validateKeywords(Map<String, Object> schema, String location, String... allowed) {
        Set<String> permitted = Set.of(allowed);
        for (String key : schema.keySet()) {
            if (!key.equals("description") && !permitted.contains(key)) {
                throw new IllegalArgumentException(location + " uses unsupported keyword '" + key + "'");
            }
        }
        if (schema.containsKey("description") && !(schema.get("description") instanceof String)) {
            throw new IllegalArgumentException(location + ".description must be a string");
        }
    }

    // SchemaDocument creates object maps with String keys.
    @SuppressWarnings("unchecked")
    private static Map<String, Object> object(Object value, String location) {
        if (value instanceof Map<?, ?> map) {
            return (Map<String, Object>) map;
        }
        throw new IllegalArgumentException(location + " must be a schema object");
    }

    private static String javaName(Object value, String location, boolean type) {
        if (!(value instanceof String name) || !IDENTIFIER.matcher(name).matches()
                || SourceVersion.isKeyword(name, SourceVersion.RELEASE_17) || RESERVED_NAMES.contains(name)
                || (type && !Character.isUpperCase(name.charAt(0)))) {
            throw new IllegalArgumentException(location + " needs a supported Java identifier");
        }
        return name;
    }
}
