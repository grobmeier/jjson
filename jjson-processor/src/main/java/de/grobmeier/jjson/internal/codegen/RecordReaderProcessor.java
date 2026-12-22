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
import de.grobmeier.jjson.annotation.JsonNullable;
import de.grobmeier.jjson.annotation.JsonOptional;
import java.io.BufferedReader;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.nio.file.NoSuchFileException;
import java.util.HashSet;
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
import javax.lang.model.util.ElementFilter;
import javax.tools.Diagnostic;
import javax.tools.StandardLocation;

/** Generates a reader that calls the annotated record's canonical constructor. */
@SupportedAnnotationTypes({
        "de.grobmeier.jjson.annotation.GenerateJsonReader",
        "de.grobmeier.jjson.annotation.JsonName",
        "de.grobmeier.jjson.annotation.JsonOptional",
        "de.grobmeier.jjson.annotation.JsonNullable"
})
public final class RecordReaderProcessor extends AbstractProcessor {
    /** Create a processor for a compiler invocation. */
    public RecordReaderProcessor() {}

    @Override
    public SourceVersion getSupportedSourceVersion() {
        return SourceVersion.latestSupported();
    }

    @Override
    public boolean process(Set<? extends TypeElement> annotations, RoundEnvironment round) {
        var reachable = new HashSet<TypeElement>();
        boolean complete = true;
        for (Element element : round.getElementsAnnotatedWith(GenerateJsonReader.class)) {
            if (!(element instanceof TypeElement type) || type.getKind() != ElementKind.RECORD
                    || !type.getModifiers().contains(Modifier.PUBLIC)
                    || type.getNestingKind() != NestingKind.TOP_LEVEL || !type.getTypeParameters().isEmpty()
                    || processingEnv.getElementUtils().getPackageOf(type).isUnnamed()) {
                error(element, "Use @GenerateJsonReader on a public, top-level, non-generic record in a named package.");
                complete = false;
                continue;
            }
            var compiler = new RecordCompiler(round.getRootElements(), this::error);
            complete &= generate(type, compiler);
            reachable.addAll(compiler.records());
        }
        // An invalid graph may leave legitimate child annotations unvisited.
        if (!complete) {
            return true;
        }
        for (Element component : round.getElementsAnnotatedWithAny(
                Set.of(JsonName.class, JsonOptional.class, JsonNullable.class))) {
            if (!reachable.contains(component.getEnclosingElement())) {
                error(component, "Add @GenerateJsonReader to the root that uses this record.");
            }
        }
        return true;
    }

    private boolean generate(TypeElement record, RecordCompiler compiler) {
        String name = record.getSimpleName().toString();
        String packageName = processingEnv.getElementUtils().getPackageOf(record).getQualifiedName().toString();
        String reader = name + "Reader";
        String qualifiedName = packageName + "." + reader;
        var contract = compiler.compile(record, packageName, reader);
        if (contract == null) {
            return false;
        }
        try {
            if (!canGenerate(packageName, reader)) {
                error(record, "Cannot generate " + qualifiedName + ". The type or source file already exists.");
                return false;
            }
            var origins = compiler.records().toArray(Element[]::new);
            try (var writer = processingEnv.getFiler().createSourceFile(qualifiedName, origins).openWriter()) {
                writer.write(ReaderSource.forRecord(contract));
            }
        } catch (IOException failure) {
            error(record, "Cannot generate " + qualifiedName + ". " + failure.getMessage());
            return false;
        }
        return true;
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
