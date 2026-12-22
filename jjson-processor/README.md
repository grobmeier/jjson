# Generate a JSON reader for a Java record

Use Java 17 or later. Annotate a record in your application.
The compiler generates a reader in the same package.
You need no schema file or Maven code generation plugin.

```java
package example;

import de.grobmeier.jjson.annotation.GenerateJsonReader;
import de.grobmeier.jjson.annotation.JsonName;

@GenerateJsonReader
public record Component(
        @JsonName("bom-ref") String reference,
        String name,
        String version) {}
```

Read a UTF-8 object with the generated class.

```java
byte[] utf8 = """
        {"version":"1","extra":[{"active":true}],"bom-ref":"c1","name":"lib"}
        """.getBytes(java.nio.charset.StandardCharsets.UTF_8);

Component component = ComponentReader.read(utf8);
System.out.println(component.reference()); // c1
```

The reader calls your canonical constructor directly in component order.
Exceptions from that constructor propagate unchanged. The reader uses no reflection.

## Nested records and lists

Annotate the root record. The compiler generates one reader for the entire object.
This [example](src/it/records/src/main/java/example/Bom.java) reads metadata, components and their tags.

```java
package example;

import de.grobmeier.jjson.annotation.GenerateJsonReader;
import de.grobmeier.jjson.annotation.JsonName;
import java.util.List;

@GenerateJsonReader
public record Bom(Metadata metadata, List<Component> components) {
    public record Metadata(String timestamp) {}
    public record Component(@JsonName("bom-ref") String reference, List<String> tags) {}
}
```

```java
byte[] utf8 = """
        {"metadata":{"timestamp":"2026-12-21T10:00:00Z"},
         "components":[{"bom-ref":"c1","tags":["api","test"]}]}
        """.getBytes(java.nio.charset.StandardCharsets.UTF_8);

Bom bom = BomReader.read(utf8);
System.out.println(bom.components().get(0).reference()); // c1
```

The processor reads child records from Java source or compiled class files.
The compiler stores all four JJSON annotations in class files with `CLASS` retention.
Java reflection cannot see them. Rebuild models compiled with an earlier
source-only snapshot once. Their old class files lack aliases and input rules.

The reader passes immutable lists to canonical constructors. Empty arrays give
empty lists. The reader preserves input order and repeated values.
Your constructors control the values the records store.

The reader applies the same checks to every record. For example, a missing
reference in the second component gives `REQUIRED` at `/components/1/bom-ref`.
A null first tag gives `TYPE` at `/components/1/tags/0` for that component.

## Optional and nullable components

Use `@JsonOptional` when the sender can omit a key.
Use `@JsonNullable` when the sender can supply JSON null.
The annotations apply independently to the component that declares them.

| Declaration | Missing key | Explicit JSON null |
| --- | --- | --- |
| `String name` | `REQUIRED` error | `TYPE` error |
| `@JsonOptional String name` | Java null | `TYPE` error |
| `@JsonNullable String name` | `REQUIRED` error | Java null |
| `@JsonOptional @JsonNullable String name` | Java null | Java null |

These rules apply to reference types, including records and lists.
Use `Long` or `Boolean` for annotated numeric or boolean primitives.
The reader preserves zero and false. It supplies no default value.
List elements and the root object must always be non-null.

### Track changes with JsonField

An update can omit a field, clear its value or supply a replacement.
Declare a [`JsonField<T>`](../jjson-stream/README.md#property-presence) component to distinguish these inputs.
The wrapper tracks presence. The annotations still determine which inputs the reader accepts.

```java
package example;

import de.grobmeier.jjson.annotation.GenerateJsonReader;
import de.grobmeier.jjson.annotation.JsonName;
import de.grobmeier.jjson.annotation.JsonNullable;
import de.grobmeier.jjson.annotation.JsonOptional;
import de.grobmeier.jjson.stream.JsonField;
import java.util.List;

@GenerateJsonReader
public record ComponentUpdate(
        @JsonName("bom-ref") String reference,
        @JsonOptional String version,
        @JsonNullable String description,
        @JsonOptional @JsonNullable JsonField<List<String>> tags) {}
```

In this [example](src/it/records/src/main/java/example/UpdateExample.java), the sender must include
`description`, even when its value is null. The reader always passes a non-null wrapper for `tags`.

| Input for `tags` | `isPresent()` | `isNull()` | `value()` |
| --- | --- | --- | --- |
| Key omitted | `false` | `false` | `null` |
| `"tags": null` | `true` | `true` | `null` |
| `"tags": []` | `true` | `false` | Immutable empty list |
| `"tags": ["api"]` | `true` | `false` | Immutable list containing `"api"` |

Use `JsonField<T>` only as the outer type of a component. Supply a supported reference type for `T`.
The compiler rejects raw wrappers, wildcards, nested wrappers and wrappers as list elements.
The wrapper adds no JSON nesting level.

## Maven configuration

Install this checkout with `mvn -Dgpg.skip=true clean install` from the repository root.
This example uses the local snapshot. The processor is absent from the 13.0.0 release.

Add the dependencies and compiler configuration to your application POM.
Use the same version for the processor and Stream.
The [BOM](../jjson-bom/README.md) can supply the Stream version.
Specify the processor version in both places.

```xml
<properties>
    <jjson.version>13.0.1-SNAPSHOT</jjson.version>
    <maven.compiler.release>17</maven.compiler.release>
</properties>
<dependencies>
    <dependency>
        <groupId>de.grobmeier.json</groupId>
        <artifactId>jjson-stream</artifactId>
        <version>${jjson.version}</version>
    </dependency>
    <dependency>
        <groupId>de.grobmeier.json</groupId>
        <artifactId>jjson-processor</artifactId>
        <version>${jjson.version}</version>
        <scope>provided</scope>
    </dependency>
</dependencies>
<build>
    <plugins>
        <plugin>
            <artifactId>maven-compiler-plugin</artifactId>
            <version>3.13.0</version>
            <configuration>
                <annotationProcessorPaths>
                    <path>
                        <groupId>de.grobmeier.json</groupId>
                        <artifactId>jjson-processor</artifactId>
                        <version>${jjson.version}</version>
                    </path>
                </annotationProcessorPaths>
            </configuration>
        </plugin>
    </plugins>
</build>
```

Run `mvn clean compile`. Maven writes `ComponentReader.java` under
`target/generated-sources/annotations/example/`. The processor and annotations
are compile-time dependencies. The only JJSON runtime dependency is
[jjson-stream](../jjson-stream/README.md).

## Gradle configuration

Run `mvn -Dgpg.skip=true clean install` from the JJSON repository root.
Use the following Groovy configuration in your application's `build.gradle`.
This example uses the local snapshot. The processor is absent from 13.0.0.

```groovy
plugins {
    id 'java'
}

repositories {
    mavenLocal()
}

def jjsonVersion = '13.0.1-SNAPSHOT'
dependencies {
    implementation "de.grobmeier.json:jjson-stream:$jjsonVersion"
    compileOnly "de.grobmeier.json:jjson-processor:$jjsonVersion"
    annotationProcessor "de.grobmeier.json:jjson-processor:$jjsonVersion"
}
```

Run `gradle compileJava`. Gradle writes the reader under
`build/generated/sources/annotationProcessor/java/main/`.
Use `compileOnly` for the annotations and `annotationProcessor` to run the processor.
Only Stream belongs on the runtime classpath.

### Incremental builds

JJSON registers an [aggregating processor](https://docs.gradle.org/current/userguide/java_plugin.html#sec:incremental_annotation_processing).
Several readers can share a child. Gradle can regenerate all readers during an
incremental build while it reuses unrelated classes. Run `gradle compileJava --info`
to see which compilation mode Gradle used.

If a separate module supplies only child records, give it the `compileOnly` dependency.
Configure the processor in the module that declares the root.
The processor reports component annotations it cannot associate with a root during compilation.

**For separate model modules, use Gradle 9.8.1 or apply this workaround.**
Gradle 8.14 can skip the consumer build when only a child annotation changes in a dependency.
The old reader then uses stale JSON keys or validation rules.
Add this input to the consumer's `build.gradle` to track the full classpath.

```groovy
tasks.named('compileJava') {
    inputs.files(classpath).withPropertyName('recordMetadata').withNormalizer(ClasspathNormalizer)
}
```

This can trigger a full consumer build when any dependency changes.
The [Gradle example](src/it/gradle/verify.sh) checks a cross-module alias change
without this extra input on Gradle 9.8.1.

## Record and input rules

- Declare a public, top-level root record in a named package.
  Child records can be public top-level records or public member records inside public types.
  A top-level child can also request its own reader with `@GenerateJsonReader`.
  Use no type parameters on records.
- Use `String`, `boolean`, `Boolean`, `long`, `Long` or `java.math.BigDecimal`.
  Integers must fit in a signed 64-bit value. Decimal values retain their scale.
- Use `java.util.List<T>` for arrays. Each item must be a record, `String`, `Boolean`,
  `Long` or `BigDecimal`. A record inside a list can contain lists.
  The processor rejects raw lists, wildcards, lists of lists, other collections and Java arrays.
- Each record and list counts as one container. The processor rejects recursive types
  and paths longer than 128 containers. You can set a lower limit when reading.
- The JSON key matches the component name unless you specify `@JsonName`.
  Keys must be unique and nonempty. Input order is unrestricted.
- Each component requires a non-null value by default, including boxed types.
  A repeated declared key gives `DUPLICATE` even if the first value was an allowed null.
- The reader checks the syntax of extra fields and skips their values.
  It rejects trailing input after the root object.
- The compiler reports unsupported declarations and conflicting reader names.
  Reserve the record name with the suffix `Reader` for the generated class.

Use `ComponentReader.read(utf8, new JsonReadLimits(8, 1024, 100))` to limit
depth, string length and array size. Import `de.grobmeier.jjson.stream.JsonReadLimits`.
Limits also apply to skipped values. A `JsonReadException` reports the
[error location](../jjson-stream/README.md) with the input key.
For example, a missing reference gives the JSON Pointer `/bom-ref`.

Use the [schema plugin](../jjson-codegen-maven-plugin/README.md) for root arrays,
maps or nullable list items.

## Verify the example

After the local installation, run the following command at the repository root.

```bash
bash jjson-processor/src/it/records/verify.sh
```

The [example](src/it/records/pom.xml) compiles without a schema and runs with Stream alone.
The separate `compare` profile generates schema readers for the flat, nested and update comparisons.

To run the [standalone Gradle example](src/it/gradle/build.gradle) and its rebuild checks, use Gradle 9.8.1.

```bash
gradle -p jjson-processor/src/it/gradle -PjjsonVersion=13.0.1-SNAPSHOT run
bash jjson-processor/src/it/gradle/verify.sh
```

The script edits a temporary copy. It checks unchanged builds, shared children,
alias and null rule changes, clean build parity and removal of obsolete readers.
