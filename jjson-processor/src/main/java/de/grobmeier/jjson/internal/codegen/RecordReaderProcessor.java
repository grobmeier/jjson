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
import de.grobmeier.jjson.annotation.JsonName;
import de.grobmeier.jjson.internal.codegen.ReaderModel.Contract;
import de.grobmeier.jjson.internal.codegen.ReaderModel.Kind;
import de.grobmeier.jjson.internal.codegen.ReaderModel.Property;
import de.grobmeier.jjson.internal.codegen.ReaderModel.Shape;
import de.grobmeier.jjson.internal.codegen.ReaderModel.Value;
import java.io.BufferedReader;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.nio.file.NoSuchFileException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import javax.annotation.processing.AbstractProcessor;
import javax.annotation.processing.RoundEnvironment;
import javax.annotation.processing.SupportedAnnotationTypes;
import javax.lang.model.SourceVersion;
import javax.lang.model.element.Element;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.NestingKind;
import javax.lang.model.element.RecordComponentElement;
import javax.lang.model.element.TypeElement;
import javax.lang.model.type.TypeMirror;
import javax.lang.model.util.ElementFilter;
import javax.tools.Diagnostic;
import javax.tools.StandardLocation;

/** Generates a reader that calls the annotated record's canonical constructor. */
@SupportedAnnotationTypes({"de.grobmeier.jjson.annotation.GenerateJsonReader", "de.grobmeier.jjson.annotation.JsonName"})
public final class RecordReaderProcessor extends AbstractProcessor {
    /** Create a processor for a compiler invocation. */
    public RecordReaderProcessor() {}

    @Override
    public SourceVersion getSupportedSourceVersion() {
        return SourceVersion.latestSupported();
    }

    @Override
    public boolean process(Set<? extends TypeElement> annotations, RoundEnvironment round) {
        for (Element component : round.getElementsAnnotatedWith(JsonName.class)) {
            if (component.getEnclosingElement().getAnnotation(GenerateJsonReader.class) == null) {
                error(component, "Add @GenerateJsonReader to the record that uses @JsonName.");
            }
        }
        for (Element element : round.getElementsAnnotatedWith(GenerateJsonReader.class)) {
            if (!(element instanceof TypeElement type) || type.getKind() != ElementKind.RECORD
                    || !type.getModifiers().contains(Modifier.PUBLIC)
                    || type.getNestingKind() != NestingKind.TOP_LEVEL || !type.getTypeParameters().isEmpty()
                    || processingEnv.getElementUtils().getPackageOf(type).isUnnamed()) {
                error(element, "Use @GenerateJsonReader on a public, top-level, non-generic record in a named package.");
                continue;
            }
            generate(type);
        }
        return true;
    }

    private void generate(TypeElement record) {
        String name = record.getSimpleName().toString();
        String packageName = processingEnv.getElementUtils().getPackageOf(record).getQualifiedName().toString();
        String reader = name + "Reader";
        String qualifiedName = packageName + "." + reader;
        var fields = new LinkedHashMap<String, Property>();
        for (var component : record.getRecordComponents()) {
            String javaName = component.getSimpleName().toString();
            JsonName alias = component.getAnnotation(JsonName.class);
            String key = alias == null ? javaName : alias.value();
            if (key.isEmpty()) {
                error(component, "Specify a nonempty JSON name.");
            } else if (fields.containsKey(key)) {
                error(component, "Duplicate JSON name '" + key + "'. Use a unique name for each component.");
            } else {
                Value value = scalar(component.asType());
                if (value == null) {
                    error(component, "Unsupported component type " + component.asType()
                            + ". Use String, boolean, Boolean, long, Long or BigDecimal.");
                } else {
                    fields.put(key, new Property(fields.size(), javaName, value, false));
                }
            }
        }
        if (fields.size() != record.getRecordComponents().size()) {
            return;
        }
        var shape = new Shape(name, fields, List.copyOf(fields.keySet()), true);
        var root = new Value(Kind.OBJECT, name, false, null, null, null, null);
        var contract = new Contract(packageName, reader, root, Map.of(name, shape));
        try {
            if (!canGenerate(packageName, reader)) {
                error(record, "Cannot generate " + qualifiedName + ". The type or source file already exists.");
                return;
            }
            try (var writer = processingEnv.getFiler().createSourceFile(qualifiedName, record).openWriter()) {
                writer.write(ReaderSource.forRecord(contract));
            }
        } catch (IOException failure) {
            error(record, "Cannot generate " + qualifiedName + ". " + failure.getMessage());
        }
    }

    // A repeat javac invocation can put its own previous classes on the class path.
    // Only the matching generated source in this compilation's output can authorize reuse.
    private boolean canGenerate(String packageName, String reader) throws IOException {
        try {
            var source = processingEnv.getFiler().getResource(StandardLocation.SOURCE_OUTPUT,
                    packageName, reader + ".java");
            try (var input = new BufferedReader(source.openReader(false))) {
                return ReaderSource.RECORD_HEADER.equals(input.readLine());
            }
        } catch (FileNotFoundException | NoSuchFileException absent) {
            return processingEnv.getElementUtils().getTypeElement(packageName + "." + reader) == null;
        }
    }

    private Value scalar(TypeMirror type) {
        String name = switch (type.getKind()) {
            case LONG -> "long";
            case BOOLEAN -> "boolean";
            case DECLARED -> ((TypeElement) processingEnv.getTypeUtils().asElement(type)).getQualifiedName().toString();
            default -> "";
        };
        Kind kind = switch (name) {
            case "java.lang.String" -> Kind.STRING;
            case "boolean", "java.lang.Boolean" -> Kind.BOOLEAN;
            case "long", "java.lang.Long" -> Kind.INTEGER;
            case "java.math.BigDecimal" -> Kind.NUMBER;
            default -> null;
        };
        return kind == null ? null : new Value(kind, name, false, null, null, null, null);
    }

    private void error(Element element, String message) {
        if (element instanceof RecordComponentElement component) {
            // javac associates the source position with the backing field.
            var fields = ElementFilter.fieldsIn(component.getEnclosingElement().getEnclosedElements());
            for (var field : fields) {
                if (field.getSimpleName().equals(component.getSimpleName())) {
                    element = field;
                    break;
                }
            }
        }
        processingEnv.getMessager().printMessage(Diagnostic.Kind.ERROR, message, element);
    }
}
