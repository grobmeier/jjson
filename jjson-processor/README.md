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

Compile the root and all child records together. The compiler discards
`@JsonName` after compilation. The processor rejects child records available
only as compiled classes because it cannot recover their aliases.
If an incremental build supplies only a compiled child, run `mvn clean compile`.

The reader passes immutable lists to canonical constructors. Empty arrays give
empty lists. The reader preserves input order and repeated values.
Your constructors control the values the records store.

The reader applies the same checks to every record. For example, a missing
reference in the second component gives `REQUIRED` at `/components/1/bom-ref`.
A null first tag gives `TYPE` at `/components/1/tags/0` for that component.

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
- Each component requires a value, including boxed types. A missing key gives
  `REQUIRED`. An explicit null gives `TYPE`. A repeated declared key gives `DUPLICATE`.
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
maps, optional fields or nullable values.

## Verify the example

After the local installation, run the following command at the repository root.

```bash
bash jjson-processor/src/it/records/verify.sh
```

The [example](src/it/records/pom.xml) compiles without a schema and runs with Stream alone.
The separate `compare` profile generates schema readers for the flat and nested comparison tests.
