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
import de.grobmeier.jjson.internal.codegen.ReaderModel.Contract;
import de.grobmeier.jjson.internal.codegen.ReaderModel.Kind;
import de.grobmeier.jjson.internal.codegen.ReaderModel.Property;
import de.grobmeier.jjson.internal.codegen.ReaderModel.Shape;
import de.grobmeier.jjson.internal.codegen.ReaderModel.Value;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BiConsumer;
import javax.lang.model.element.Element;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.NestingKind;
import javax.lang.model.element.RecordComponentElement;
import javax.lang.model.element.TypeElement;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.TypeMirror;

/** Resolve one annotated root and its reachable source records. */
final class RecordCompiler {
    // Match JsonReadLimits without putting Stream on the processor path.
    private static final int MAX_CONTAINERS = 128;

    // Include the longest remaining path when reusing a type at another depth.
    private record Resolved(Value value, int height) {}

    private final Set<? extends Element> sources;
    private final BiConsumer<Element, String> error;
    private final Map<TypeElement, Resolved> types = new LinkedHashMap<>();
    private final Map<String, Shape> shapes = new LinkedHashMap<>();

    RecordCompiler(Set<? extends Element> sources, BiConsumer<Element, String> error) {
        this.sources = sources;
        this.error = error;
    }

    Set<TypeElement> records() {
        return types.keySet();
    }

    Contract compile(TypeElement root, String packageName, String reader) {
        Resolved result = object(root, root, 0);
        return result == null ? null : new Contract(packageName, reader, result.value(), shapes);
    }

    private Resolved object(TypeElement type, Element site, int depth) {
        if (types.containsKey(type)) {
            Resolved existing = types.get(type);
            if (existing == null) {
                error.accept(site, "Recursive record reference to " + type + ".");
            } else if (depth + existing.height() > MAX_CONTAINERS) {
                return tooDeep(site);
            }
            return existing;
        }
        if (depth >= MAX_CONTAINERS) {
            return tooDeep(site);
        }
        if (!isSourceRecord(type, site)) {
            return null;
        }

        // Reserve an independent method suffix before resolving any children.
        String suffix = "Record" + types.size();
        types.put(type, null);
        int height = 1;
        var fields = new LinkedHashMap<String, Property>();
        for (var component : type.getRecordComponents()) {
            String javaName = component.getSimpleName().toString();
            JsonName alias = component.getAnnotation(JsonName.class);
            String key = alias == null ? javaName : alias.value();
            if (key.isEmpty()) {
                error.accept(component, "Specify a nonempty JSON name.");
                return null;
            }
            if (fields.containsKey(key)) {
                error.accept(component, "Duplicate JSON name '" + key + "'. Use a unique name for each component.");
                return null;
            }
            Resolved field = resolve(component.asType(), component, depth + 1, false);
            if (field == null) {
                return null;
            }
            height = Math.max(height, 1 + field.height());
            fields.put(key, new Property(fields.size(), javaName, field.value(), false));
        }
        String name = type.getQualifiedName().toString();
        shapes.put(name, new Shape(name, suffix, fields, List.copyOf(fields.keySet()), true));
        var result = new Resolved(new Value(Kind.OBJECT, name, false, null, null, null, null), height);
        types.put(type, result);
        return result;
    }

    private boolean isSourceRecord(TypeElement type, Element site) {
        if (!type.getTypeParameters().isEmpty()) {
            error.accept(site, "Use a non-generic child record.");
            return false;
        }
        TypeElement owner = type;
        while (true) {
            if (!owner.getModifiers().contains(Modifier.PUBLIC)) {
                error.accept(site, "Use a public child record inside public enclosing types.");
                return false;
            }
            if (owner.getNestingKind() == NestingKind.TOP_LEVEL) {
                break;
            }
            if (!(owner.getEnclosingElement() instanceof TypeElement enclosing)) {
                error.accept(site, "Use a top-level or member record.");
                return false;
            }
            owner = enclosing;
        }
        if (!sources.contains(owner)) {
            error.accept(site, "Compile " + type + " with the root record. Compiled classes lose @JsonName aliases.");
            return false;
        }
        return true;
    }

    private Resolved resolve(TypeMirror type, RecordComponentElement site, int depth, boolean listItem) {
        String name = switch (type.getKind()) {
            case LONG -> "long";
            case BOOLEAN -> "boolean";
            default -> "";
        };
        if (type instanceof DeclaredType declared) {
            var element = (TypeElement) declared.asElement();
            name = element.getQualifiedName().toString();
            if (element.getKind() == ElementKind.RECORD) {
                return object(element, site, depth);
            }
            if (name.equals("java.util.List")) {
                if (listItem || declared.getTypeArguments().size() != 1) {
                    error.accept(site, "Use List<T> with a scalar or record item type.");
                    return null;
                }
                return list(declared.getTypeArguments().get(0), site, depth);
            }
        }
        Kind kind = switch (name) {
            case "java.lang.String" -> Kind.STRING;
            case "boolean", "java.lang.Boolean" -> Kind.BOOLEAN;
            case "long", "java.lang.Long" -> Kind.INTEGER;
            case "java.math.BigDecimal" -> Kind.NUMBER;
            default -> null;
        };
        if (kind == null) {
            error.accept(site, "Unsupported component type " + type + ". Use a supported scalar, record or List<T>.");
            return null;
        }
        return new Resolved(new Value(kind, name, false, null, null, null, null), 0);
    }

    private Resolved list(TypeMirror itemType, RecordComponentElement site, int depth) {
        if (depth >= MAX_CONTAINERS) {
            return tooDeep(site);
        }
        Resolved item = resolve(itemType, site, depth + 1, true);
        if (item == null) {
            return null;
        }
        String list = "java.util.List<" + item.value().javaType() + ">";
        return new Resolved(new Value(Kind.ARRAY, list, false, null, null, item.value(), null),
                1 + item.height());
    }

    private Resolved tooDeep(Element site) {
        error.accept(site, "The type path exceeds " + MAX_CONTAINERS + " containers. Count each record and list.");
        return null;
    }
}
