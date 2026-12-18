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

    enum Kind { OBJECT, ARRAY, MAP, STRING, BOOLEAN, INTEGER, NUMBER }

    record Size(int min, int max) {}

    record Value(Kind kind, String javaType, boolean nullable, Size size, NumericRange range,
            Value item, ScalarChoices choices) {
        static Value scalar(Map<String, Object> schema, String location, Kind kind,
                String javaType, boolean nullable, Size size, NumericRange range) {
            var choices = ScalarChoices.compile(schema, location, kind, nullable, size, range);
            return new Value(kind, javaType, nullable, size, range, null, choices);
        }
    }

    record Property(int index, String javaName, Value value, boolean trackPresence) {}
    record Shape(String name, Map<String, Property> properties, List<String> required, boolean allowExtra) {}
    record Contract(String packageName, String readerName, Value root, Map<String, Shape> objects) {}

    private final Map<String, Object> definitions;
    private final String readerName;
    private final Map<String, Shape> objects = new LinkedHashMap<>();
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
        if (root.kind() != Kind.OBJECT && root.kind() != Kind.MAP && root.kind() != Kind.ARRAY) {
            throw new IllegalArgumentException("The root type must be object or array");
        }
        for (String name : definitions.keySet()) {
            compileReference(LOCAL_REFERENCE + name, "$defs");
        }

        return new Contract(packageName, readerName, root, objects);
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
            validateKeywords(schema, location, "type", "minLength", "maxLength", "enum", "const");
            return Value.scalar(schema, location, Kind.STRING, "String", nullable,
                    size(schema, location, "Length"), null);
        }
        if ("boolean".equals(type)) {
            validateKeywords(schema, location, "type", "enum", "const");
            return Value.scalar(schema, location, Kind.BOOLEAN, "java.lang.Boolean", nullable, null, null);
        }
        if ("integer".equals(type) || "number".equals(type)) {
            validateKeywords(schema, location, "type", "minimum", "maximum", "exclusiveMinimum",
                    "exclusiveMaximum", "enum", "const");
            boolean integer = "integer".equals(type);
            return Value.scalar(schema, location, integer ? Kind.INTEGER : Kind.NUMBER,
                    integer ? "java.lang.Long" : "java.math.BigDecimal",
                    nullable, null, NumericRange.compile(schema, location, integer));
        }
        if ("array".equals(type)) {
            validateKeywords(schema, location, "type", "items", "minItems", "maxItems");
            String itemLocation = location + ".items";
            Value item = compileValue(object(schema.get("items"), itemLocation), itemLocation);
            if (item.kind() == Kind.ARRAY) {
                throw new IllegalArgumentException(location + " does not support arrays of arrays");
            }
            return new Value(Kind.ARRAY, "List<" + item.javaType() + ">", nullable,
                    size(schema, location, "Items"), null, item, null);
        }
        if ("object".equals(type)) {
            if (schema.get("additionalProperties") instanceof Map<?, ?>) {
                return compileMap(schema, location, nullable);
            }
            return compileObject(schema, location, nullable);
        }
        throw new IllegalArgumentException(location + " uses an unsupported type");
    }

    private Value compileMap(Map<String, Object> schema, String location, boolean nullable) {
        validateKeywords(schema, location, "type", "title", "additionalProperties");
        if (schema.containsKey("title") && !(schema.get("title") instanceof String)) {
            throw new IllegalArgumentException(location + ".title must be a string");
        }
        String path = location + ".additionalProperties";
        Value item = compileValue(object(schema.get("additionalProperties"), path), path);
        if (item.kind() == Kind.ARRAY || item.kind() == Kind.MAP) {
            throw new IllegalArgumentException(path + " must describe a scalar or record");
        }
        return new Value(Kind.MAP, "java.util.Map<String, " + item.javaType() + ">", nullable,
                null, null, item, null);
    }

    private Value compileObject(Map<String, Object> schema, String location, boolean nullable) {
        validateKeywords(schema, location, "type", "title", "properties", "required", "additionalProperties");
        if (!(schema.getOrDefault("additionalProperties", true) instanceof Boolean allowExtra)) {
            throw new IllegalArgumentException(location + ".additionalProperties must be a boolean or schema");
        }
        String name = javaName(schema.get("title"), location + ".title", true);
        if (name.equals(readerName) || objects.containsKey(name)) {
            throw new IllegalArgumentException(location + " reuses Java type " + name);
        }
        // Reserve the name while checking nested declarations.
        objects.put(name, null);
        Map<String, Object> properties = object(schema.getOrDefault("properties", Map.of()), location + ".properties");
        List<String> required = requiredNames(schema.getOrDefault("required", List.of()), properties, location);
        var fields = new LinkedHashMap<String, Property>();
        var javaNames = new HashSet<String>();
        if (properties.size() > 254) {
            throw new IllegalArgumentException(location + " exceeds the Java record limit of 254 components");
        }
        for (var entry : properties.entrySet()) {
            String property = entry.getKey();
            String path = location + "." + property;
            var definition = new LinkedHashMap<>(object(entry.getValue(), path));
            String alias = javaName(definition.getOrDefault("x-java-name", property), path, false);
            definition.remove("x-java-name");
            if (!(definition.getOrDefault("x-java-presence", false) instanceof Boolean trackPresence)) {
                throw new IllegalArgumentException(path + ".x-java-presence must be a boolean");
            }
            definition.remove("x-java-presence");
            if (!javaNames.add(alias)) {
                throw new IllegalArgumentException(path + " reuses Java component " + alias);
            }
            fields.put(property, new Property(fields.size(), alias, compileValue(definition, path), trackPresence));
        }
        objects.put(name, new Shape(name, fields, required, allowExtra));
        return new Value(Kind.OBJECT, name, nullable, null, null, null, null);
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

    private static Size size(Map<String, Object> schema, String location, String suffix) {
        int min = count(schema, location, "min" + suffix, 0);
        int max = count(schema, location, "max" + suffix, Integer.MAX_VALUE);
        if (min > max) {
            throw new IllegalArgumentException(location + ".min" + suffix + " exceeds max" + suffix);
        }
        return min == 0 && max == Integer.MAX_VALUE ? null : new Size(min, max);
    }

    private static int count(Map<String, Object> schema, String location, String key, int fallback) {
        if (!schema.containsKey(key)) {
            return fallback;
        }
        if (!(schema.get(key) instanceof BigInteger bound) || bound.signum() < 0 || bound.bitLength() > 31) {
            throw new IllegalArgumentException(location + "." + key + " must be a non-negative Java integer");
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
