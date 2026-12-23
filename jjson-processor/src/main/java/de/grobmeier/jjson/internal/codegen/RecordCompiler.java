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
import de.grobmeier.jjson.annotation.JsonDynamicObject;
import de.grobmeier.jjson.annotation.JsonIntegerToken;
import de.grobmeier.jjson.annotation.JsonName;
import de.grobmeier.jjson.annotation.JsonNullable;
import de.grobmeier.jjson.annotation.JsonOptional;
import de.grobmeier.jjson.annotation.SpringMvcListWriter;
import de.grobmeier.jjson.internal.codegen.ReaderModel.Contract;
import de.grobmeier.jjson.internal.codegen.ReaderModel.IntegerToken;
import de.grobmeier.jjson.internal.codegen.ReaderModel.Kind;
import de.grobmeier.jjson.internal.codegen.ReaderModel.Property;
import de.grobmeier.jjson.internal.codegen.ReaderModel.Shape;
import de.grobmeier.jjson.internal.codegen.ReaderModel.Value;
import java.util.ArrayList;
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

/** Resolve one annotated root and its reachable records. */
final class RecordCompiler {
    // Match JsonReadLimits without putting Stream on the processor path.
    private static final int MAX_CONTAINERS = 128;

    // Include the longest remaining path when reusing a type at another depth.
    private record Resolved(Value value, int height) {}

    private boolean reading;
    private final BiConsumer<Element, String> error;
    private final Map<TypeElement, Resolved> types = new LinkedHashMap<>();
    private final Map<String, Shape> shapes = new LinkedHashMap<>();

    RecordCompiler(BiConsumer<Element, String> error) {
        this.error = error;
    }

    Set<TypeElement> records() {
        return types.keySet();
    }

    Contract compile(TypeElement root, String packageName, String reader) {
        reading = root.getAnnotation(GenerateJsonReader.class) != null;
        int ancestors = root.getAnnotation(SpringMvcListWriter.class) == null ? 0 : 1;
        Resolved result = object(root, root, ancestors);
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
        if (!isAccessibleRecord(type, site)) {
            return null;
        }

        // Reserve an independent method suffix before resolving any children.
        String suffix = "Record" + types.size();
        types.put(type, null);
        int height = 1;
        var fields = new LinkedHashMap<String, Property>();
        var required = new ArrayList<String>();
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
            boolean optional = component.getAnnotation(JsonOptional.class) != null;
            boolean nullable = component.getAnnotation(JsonNullable.class) != null;
            boolean trackPresence = isJsonField(component.asType());
            Resolved field = componentValue(component, depth + 1, optional || nullable, trackPresence);
            if (field == null) {
                return null;
            }
            height = Math.max(height, 1 + field.height());
            if (!optional) {
                required.add(key);
            }
            // Nullability belongs to this use of a child, not its cached record type.
            Value value = nullable ? field.value().asNullable() : field.value();
            JsonIntegerToken rule = component.getAnnotation(JsonIntegerToken.class);
            IntegerToken token = null;
            if (rule != null) {
                if (value.kind() != Kind.INTEGER) {
                    error.accept(component, "Use @JsonIntegerToken only on long, Long or JsonField<Long>.");
                    return null;
                }
                if (rule.min() > rule.max()) {
                    error.accept(component, "Set @JsonIntegerToken min to a value less than or equal to max.");
                    return null;
                }
                token = new IntegerToken(rule.min(), rule.max());
            }
            fields.put(key, new Property(fields.size(), javaName, value, trackPresence, token));
        }
        String name = type.getQualifiedName().toString();
        shapes.put(name, new Shape(name, suffix, fields, List.copyOf(required), true));
        var result = new Resolved(new Value(Kind.OBJECT, name, false, null, null, null, null), height);
        types.put(type, result);
        return result;
    }

    private Resolved componentValue(RecordComponentElement component, int depth,
            boolean needsReference, boolean trackPresence) {
        TypeMirror fieldType = component.asType();
        if (component.getAnnotation(JsonDynamicObject.class) != null) {
            if (reading) {
                error.accept(component, "Use @JsonDynamicObject only in writer graphs.");
                return null;
            }
            if (!named(fieldType, "java.util.Map") || !(fieldType instanceof DeclaredType map)
                    || map.getTypeArguments().size() != 2
                    || !named(map.getTypeArguments().get(0), "java.lang.String")
                    || !named(map.getTypeArguments().get(1), "java.lang.Object")) {
                error.accept(component, "Use @JsonDynamicObject only on Map<String, Object>.");
                return null;
            }
            if (depth >= MAX_CONTAINERS) return tooDeep(component);
            return new Resolved(new Value(Kind.MAP, "java.util.Map<java.lang.String, java.lang.Object>",
                    false, null, null, null, null), 1);
        }
        if (needsReference && fieldType.getKind().isPrimitive()) {
            String suggestion = switch (fieldType.getKind()) {
                case INT -> "Integer";
                case DOUBLE -> "Double";
                case LONG -> "Long";
                case BOOLEAN -> "Boolean";
                default -> "a supported reference type";
            };
            error.accept(component, "Use " + suggestion + " for an optional or nullable component.");
            return null;
        }
        if (trackPresence) {
            var arguments = ((DeclaredType) fieldType).getTypeArguments();
            if (arguments.size() != 1 || !(arguments.get(0) instanceof DeclaredType)) {
                error.accept(component, "Specify a concrete JsonField<T> value type.");
                return null;
            }
            fieldType = arguments.get(0);
        }
        return resolve(fieldType, component, depth, false);
    }

    private static boolean named(TypeMirror type, String name) {
        return type instanceof DeclaredType declared
                && ((TypeElement) declared.asElement()).getQualifiedName().contentEquals(name);
    }

    private static boolean isJsonField(TypeMirror type) {
        return named(type, ReaderModel.FIELD_TYPE);
    }

    private boolean isAccessibleRecord(TypeElement type, Element site) {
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
        return true;
    }

    private Resolved resolve(TypeMirror type, RecordComponentElement site, int depth, boolean listItem) {
        String name = switch (type.getKind()) {
            case INT -> "int";
            case DOUBLE -> "double";
            case LONG -> "long";
            case BOOLEAN -> "boolean";
            default -> "";
        };
        if (type instanceof DeclaredType declared) {
            var element = (TypeElement) declared.asElement();
            name = element.getQualifiedName().toString();
            if (name.equals(ReaderModel.FIELD_TYPE)) {
                error.accept(site, "Use JsonField<T> only as the outer type of a record component.");
                return null;
            }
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
            case "int", "java.lang.Integer" -> Kind.INT32;
            case "long", "java.lang.Long" -> Kind.INTEGER;
            case "java.math.BigDecimal" -> Kind.NUMBER;
            case "double", "java.lang.Double" -> reading ? null : Kind.NUMBER;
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
