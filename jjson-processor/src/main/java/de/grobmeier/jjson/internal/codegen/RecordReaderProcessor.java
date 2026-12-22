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
import de.grobmeier.jjson.annotation.GenerateJsonWriter;
import de.grobmeier.jjson.annotation.JakartaRestReader;
import de.grobmeier.jjson.annotation.JakartaRestWriter;
import de.grobmeier.jjson.annotation.JsonDynamicObject;
import de.grobmeier.jjson.annotation.JsonIntegerToken;
import de.grobmeier.jjson.annotation.JsonName;
import de.grobmeier.jjson.annotation.JsonNullable;
import de.grobmeier.jjson.annotation.JsonOptional;
import de.grobmeier.jjson.annotation.SpringMvcListWriter;
import de.grobmeier.jjson.annotation.SpringMvcReader;
import de.grobmeier.jjson.annotation.SpringMvcWriter;
import java.io.BufferedReader;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.nio.file.NoSuchFileException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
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

/** Generates record readers, writers and explicitly selected HTTP adapters. */
@SupportedAnnotationTypes({
        "de.grobmeier.jjson.annotation.GenerateJsonReader",
        "de.grobmeier.jjson.annotation.GenerateJsonWriter",
        "de.grobmeier.jjson.annotation.JakartaRestReader",
        "de.grobmeier.jjson.annotation.JakartaRestWriter",
        "de.grobmeier.jjson.annotation.JsonDynamicObject",
        "de.grobmeier.jjson.annotation.JsonIntegerToken",
        "de.grobmeier.jjson.annotation.JsonName",
        "de.grobmeier.jjson.annotation.JsonOptional",
        "de.grobmeier.jjson.annotation.JsonNullable",
        "de.grobmeier.jjson.annotation.SpringMvcListWriter",
        "de.grobmeier.jjson.annotation.SpringMvcReader",
        "de.grobmeier.jjson.annotation.SpringMvcWriter"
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
        var checkedOutputs = new HashSet<TypeElement>();
        boolean complete = true;
        var roots = new LinkedHashSet<Element>(round.getElementsAnnotatedWith(GenerateJsonReader.class));
        roots.addAll(round.getElementsAnnotatedWith(GenerateJsonWriter.class));
        roots.addAll(round.getElementsAnnotatedWith(SpringMvcListWriter.class));
        roots.addAll(round.getElementsAnnotatedWith(SpringMvcWriter.class));
        roots.addAll(round.getElementsAnnotatedWith(JakartaRestWriter.class));
        for (var adapter : List.of(JakartaRestReader.class, SpringMvcReader.class)) {
            for (Element element : round.getElementsAnnotatedWith(adapter)) {
                if (element.getAnnotation(GenerateJsonReader.class) == null) {
                    roots.remove(element);
                    error(element, "Use @" + adapter.getSimpleName() + " with @GenerateJsonReader on the same record.");
                    complete = false;
                }
            }
        }
        for (Element element : roots) {
            if (!(element instanceof TypeElement type) || type.getKind() != ElementKind.RECORD
                    || !type.getModifiers().contains(Modifier.PUBLIC)
                    || !validRoot(type) || !type.getTypeParameters().isEmpty()
                    || processingEnv.getElementUtils().getPackageOf(type).isUnnamed()) {
                error(element, "Use a public, top-level, non-generic record in a named package.");
                complete = false;
                continue;
            }
            var compiler = new RecordCompiler(this::error);
            complete &= generate(type, compiler);
            reachable.addAll(compiler.records());
            if (type.getAnnotation(GenerateJsonWriter.class) != null || type.getAnnotation(SpringMvcWriter.class) != null
                    || type.getAnnotation(SpringMvcListWriter.class) != null
                    || type.getAnnotation(JakartaRestWriter.class) != null) {
                for (TypeElement model : compiler.records()) {
                    if (checkedOutputs.add(model)) warnAboutJackson(model);
                }
            }
        }
        // An invalid graph may leave legitimate child annotations unvisited.
        if (!complete) {
            return true;
        }
        for (Element component : round.getElementsAnnotatedWithAny(
                Set.of(JsonDynamicObject.class, JsonIntegerToken.class, JsonName.class,
                        JsonOptional.class, JsonNullable.class))) {
            if (!reachable.contains(component.getEnclosingElement())) {
                error(component, "Add @GenerateJsonReader, @GenerateJsonWriter or an HTTP writer annotation to the root that uses this record.");
            }
        }
        return true;
    }

    // Record component annotations can appear on the backing field or accessor instead.
    private void warnAboutJackson(TypeElement model) {
        var annotations = new LinkedHashSet<String>();
        collectJackson(model, annotations);
        for (var member : model.getEnclosedElements()) {
            if (member.getKind() == ElementKind.RECORD_COMPONENT || member.getKind() == ElementKind.FIELD
                    || member.getKind() == ElementKind.METHOD) {
                collectJackson(member, annotations);
            }
        }
        if (!annotations.isEmpty()) {
            processingEnv.getMessager().printMessage(Diagnostic.Kind.WARNING,
                    "JJSON record writers ignore " + String.join(", ", annotations)
                            + " on " + model.getQualifiedName() + ". All record components can appear in the output."
                            + " Use a dedicated output record.", model);
        }
    }

    private static void collectJackson(Element element, Set<String> names) {
        for (var mirror : element.getAnnotationMirrors()) {
            var annotation = (TypeElement) mirror.getAnnotationType().asElement();
            String name = annotation.getQualifiedName().toString();
            if (name.startsWith("com.fasterxml.jackson.annotation.")
                    || name.startsWith("com.fasterxml.jackson.databind.annotation.")
                    || name.startsWith("tools.jackson.databind.annotation.")) {
                names.add("@" + annotation.getSimpleName());
            }
        }
    }

    private static boolean validRoot(TypeElement type) {
        if (type.getNestingKind() == NestingKind.TOP_LEVEL) return true;
        return type.getNestingKind() == NestingKind.MEMBER
                && type.getEnclosingElement() instanceof TypeElement owner
                && owner.getKind() == ElementKind.CLASS && owner.getNestingKind() == NestingKind.TOP_LEVEL
                && owner.getModifiers().contains(Modifier.PUBLIC) && owner.getTypeParameters().isEmpty()
                && type.getAnnotation(SpringMvcWriter.class) != null
                && type.getAnnotation(GenerateJsonReader.class) == null
                && type.getAnnotation(GenerateJsonWriter.class) == null
                && type.getAnnotation(JakartaRestWriter.class) == null
                && type.getAnnotation(SpringMvcListWriter.class) == null;
    }

    private boolean generate(TypeElement record, RecordCompiler compiler) {
        String name = record.getSimpleName().toString();
        if (record.getNestingKind() == NestingKind.MEMBER) {
            name = record.getEnclosingElement().getSimpleName() + "_" + name;
        }
        String packageName = processingEnv.getElementUtils().getPackageOf(record).getQualifiedName().toString();
        String reader = name + "Reader";
        var contract = compiler.compile(record, packageName, reader);
        if (contract == null) {
            return false;
        }
        var outputs = new ArrayList<Output>();
        if (record.getAnnotation(GenerateJsonReader.class) != null) {
            outputs.add(new Output(reader, ReaderSource.RECORD_HEADER, ReaderSource.forRecord(contract)));
        }
        var writer = record.getAnnotation(GenerateJsonWriter.class);
        if (writer != null) {
            if (!validLimit(record, "@GenerateJsonWriter", writer.maxBytes())) return false;
            String companion = name + "Writer";
            outputs.add(new Output(companion, WriterSource.HEADER,
                    WriterSource.forRecord(contract, companion, writer.maxBytes())));
        }
        var rest = record.getAnnotation(JakartaRestReader.class);
        if (rest != null) {
            if (!validAdapter(record, "@JakartaRestReader", rest.maxBytes(),
                    "jakarta.ws.rs.ext.MessageBodyReader", "the Jakarta REST API")) {
                return false;
            }
            outputs.add(new Output(name + "BodyReader", JakartaRestSource.HEADER,
                    JakartaRestSource.forRecord(packageName, name, rest.maxBytes())));
        }
        var restWriter = record.getAnnotation(JakartaRestWriter.class);
        if (restWriter != null) {
            if (!validAdapter(record, "@JakartaRestWriter", restWriter.maxBytes(),
                    "jakarta.ws.rs.ext.MessageBodyWriter", "the Jakarta REST API")) {
                return false;
            }
            outputs.add(new Output(name + "BodyWriter", JakartaRestWriterSource.HEADER,
                    JakartaRestWriterSource.forRecord(contract, name, restWriter.maxBytes())));
        }
        var mvc = record.getAnnotation(SpringMvcReader.class);
        var mvcWriter = record.getAnnotation(SpringMvcWriter.class);
        if (mvc != null || mvcWriter != null) {
            String api = "org.springframework.http.converter.HttpMessageConverter";
            if (mvc != null && !validAdapter(record, "@SpringMvcReader", mvc.maxBytes(), api, "Spring Web")) {
                return false;
            }
            if (mvcWriter != null && !validAdapter(record, "@SpringMvcWriter", mvcWriter.maxBytes(), api, "Spring Web")) {
                return false;
            }
            outputs.add(new Output(name + "HttpMessageConverter", SpringMvcSource.HEADER,
                    SpringMvcSource.forRecord(contract, name, mvc, mvcWriter)));
        }
        var list = record.getAnnotation(SpringMvcListWriter.class);
        if (list != null) {
            if (!validAdapter(record, "@SpringMvcListWriter", list.maxBytes(),
                    "org.springframework.http.converter.GenericHttpMessageConverter", "Spring Web")) return false;
            if (list.maxItems() < 0 || list.maxItems() > 65_536) {
                error(record, "Set @SpringMvcListWriter maxItems to a value from 0 to 65536.");
                return false;
            }
            outputs.add(new Output(name + "ListHttpMessageConverter", SpringMvcSource.LIST_HEADER,
                    SpringMvcSource.forList(contract, name, list)));
        }
        String qualifiedName = null;
        try {
            // Check every output before writing any file.
            for (var output : outputs) {
                qualifiedName = packageName + "." + output.name();
                if (!canGenerate(packageName, output.name(), output.header())) {
                    error(record, "Cannot generate " + qualifiedName + ". The type or source file already exists.");
                    return false;
                }
            }
            var origins = compiler.records().toArray(Element[]::new);
            for (var output : outputs) {
                qualifiedName = packageName + "." + output.name();
                write(qualifiedName, origins, output.source());
            }
        } catch (IOException failure) {
            error(record, "Cannot generate " + qualifiedName + ". " + failure.getMessage());
            return false;
        }
        return true;
    }

    private record Output(String name, String header, String source) {}

    private boolean validLimit(TypeElement record, String annotation, int limit) {
        if (limit < 1 || limit == Integer.MAX_VALUE) {
            error(record, "Set " + annotation + " maxBytes to a value from 1 to 2147483646.");
            return false;
        }
        return true;
    }

    private boolean validAdapter(TypeElement record, String annotation, int limit, String api, String dependency) {
        if (!validLimit(record, annotation, limit)) return false;
        if (processingEnv.getElementUtils().getTypeElement(api) == null) {
            error(record, "Add " + dependency + " to the application compile classpath for " + annotation + ".");
            return false;
        }
        return true;
    }

    private void write(String qualifiedName, Element[] origins, String source) throws IOException {
        try (var writer = processingEnv.getFiler().createSourceFile(qualifiedName, origins).openWriter()) {
            writer.write(source);
        }
    }

    // A repeat javac invocation can put its own previous classes on the class path.
    // Only the matching generated source in this compilation's output can authorize reuse.
    private boolean canGenerate(String packageName, String reader, String header) throws IOException {
        try {
            var source = processingEnv.getFiler().getResource(StandardLocation.SOURCE_OUTPUT,
                    packageName, reader + ".java");
            try (var input = new BufferedReader(source.openReader(false))) {
                return header.equals(input.readLine());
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
