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

import de.grobmeier.jjson.internal.codegen.ReaderModel.Contract;
import de.grobmeier.jjson.internal.codegen.ReaderModel.Property;
import de.grobmeier.jjson.internal.codegen.ReaderModel.Shape;
import de.grobmeier.jjson.internal.codegen.ReaderModel.Value;

/** Generate the record encoder shared by standalone writers and HTTP adapters. */
final class ResponseBodySource {
    private final Contract contract;
    private final StringBuilder code = new StringBuilder();

    private ResponseBodySource(Contract contract) {
        this.contract = contract;
    }

    static String forRecord(Contract contract, int maxBytes) {
        return "    private volatile int capacity = 256;\n" + encoder(contract, maxBytes);
    }

    static String encoder(Contract contract, int maxBytes) {
        return new ResponseBodySource(contract).emit(maxBytes, null);
    }

    static String forList(Contract contract, int maxBytes, int maxItems) {
        return "    private volatile int capacity = 256;\n" + new ResponseBodySource(contract).emit(maxBytes, maxItems);
    }

    private String emit(int maxBytes, Integer maxItems) {
        line(1, "private static final class ResponseBody extends de.grobmeier.jjson.stream.JsonResponseBuffer {");
        String type = contract.root().javaType();
        String input = maxItems == null ? type : "java.util.List<" + type + ">";
        line(2, "ResponseBody(" + input + " value, int capacity) {");
        line(3, "super(" + maxBytes + ", capacity);");
        if (maxItems == null) {
            writeValue(contract.root(), "value", 3);
        } else {
            line(3, "beginArray();");
            line(3, "int index = 0;");
            line(3, "for (var item : value) {");
            line(4, "if (index >= " + maxItems + ") throw new IllegalArgumentException(\"Too many items\");");
            line(4, "element(index++);");
            line(4, "java.util.Objects.requireNonNull(item);");
            writeValue(contract.root(), "item", 4);
            line(3, "}");
            line(3, "endArray();");
        }
        line(2, "}");
        for (Shape shape : contract.objects().values()) {
            code.append('\n');
            shape.properties().forEach((key, property) -> {
                if (plainKey(key)) {
                    String prefix = ReaderSource.literal(",\"" + key + "\":");
                    line(2, "private static final byte[] " + constant(shape, property) + " = "
                            + prefix + ".getBytes(java.nio.charset.StandardCharsets.US_ASCII);");
                }
            });
            line(2, "private void write" + shape.methodSuffix() + "(" + shape.name() + " record) {");
            line(3, "beginObject();");
            line(3, "int count = 0;");
            shape.properties().forEach((key, property) ->
                    field(plainKey(key) ? constant(shape, property) : ReaderSource.literal(key), property, !shape.required().contains(key)));
            line(3, "endObject();");
            line(2, "}");
        }
        line(1, "}");
        return code.toString();
    }

    private static boolean plainKey(String key) {
        return key.chars().allMatch(ch -> ch >= 32 && ch < 127 && ch != '"' && ch != '\\'
                && ch != '<' && ch != '>' && ch != '&');
    }

    private static String constant(Shape shape, Property property) {
        return "KEY_" + shape.methodSuffix() + "_" + property.index();
    }

    private void field(String key, Property property, boolean optional) {
        String name = "field" + property.index();
        Value type = property.value();
        line(3, "var " + name + " = record." + property.javaName() + "();");
        String present = null;
        if (property.trackPresence()) {
            present = name + ".isPresent()";
            if (!optional) {
                line(3, "if (!" + present + ") throw new IllegalArgumentException(\"Missing required field\");");
                present = null;
            }
        } else if (optional && !type.nullable()) {
            present = name + " != null";
        }
        if (present != null) line(3, "if (" + present + ") {");
        int level = present == null ? 3 : 4;
        line(level, "property(count++, " + key + ");");
        if (property.trackPresence()) {
            line(level, "var value" + property.index() + " = " + name + ".value();");
            name = "value" + property.index();
        }
        if (type.nullable()) {
            line(level, "if (" + name + " == null) {");
            line(level + 1, "scalar(null);");
            line(level, "} else {");
            writeField(property, name, level + 1);
            line(level, "}");
        } else {
            if (!type.javaType().equals("int") && !type.javaType().equals("long")
                    && !type.javaType().equals("boolean") && !type.javaType().equals("double")) {
                line(level, "java.util.Objects.requireNonNull(" + name + ");");
            }
            writeField(property, name, level);
        }
        if (present != null) line(3, "}");
    }

    private void writeField(Property property, String value, int level) {
        if (property.token() != null) {
            line(level, "integer(" + value + ", " + property.token().arguments() + ");");
        } else {
            writeValue(property.value(), value, level);
        }
    }

    private void writeValue(Value type, String value, int level) {
        switch (type.kind()) {
            case OBJECT -> line(level, "write" + contract.objects().get(type.javaType()).methodSuffix()
                    + "(" + value + ");");
            case ARRAY -> {
                line(level, "beginArray();");
                line(level, "{");
                line(level + 1, "int index = 0;");
                line(level + 1, "for (var item : " + value + ") {");
                line(level + 2, "element(index++);");
                line(level + 2, "java.util.Objects.requireNonNull(item);");
                writeValue(type.item(), "item", level + 2);
                line(level + 1, "}");
                line(level, "}");
                line(level, "endArray();");
            }
            case INT32, INTEGER -> line(level, "integer(" + value + ");");
            case BOOLEAN, STRING, NUMBER -> line(level, "scalar(" + value + ");");
            case MAP -> line(level, "dynamicObject(" + value + ");");
        }
    }

    private void line(int level, String text) {
        code.append("    ".repeat(level)).append(text).append('\n');
    }
}
