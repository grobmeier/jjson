# JJSON Codegen Maven Plugin

Use Java 17 and Maven 3.9.6 or later. Add [jjson-stream](../jjson-stream/README.md)
as a dependency.
Add the plugin with a `generate` execution. Set the plugin and runtime to the
same version.

```xml
<properties>
  <jjson.version>11</jjson.version>
</properties>
```

```xml
<dependency>
  <groupId>de.grobmeier.json</groupId>
  <artifactId>jjson-stream</artifactId>
  <version>${jjson.version}</version>
</dependency>
```

```xml
<plugin>
  <groupId>de.grobmeier.json</groupId>
  <artifactId>jjson-codegen-maven-plugin</artifactId>
  <version>${jjson.version}</version>
  <executions>
    <execution>
      <goals><goal>generate</goal></goals>
      <configuration>
        <schema>${project.basedir}/src/main/schema/cyclonedx.json</schema>
        <packageName>example.generated</packageName>
        <readerClass>CdxReader</readerClass>
      </configuration>
    </execution>
  </executions>
</plugin>
```

The goal runs in `generate-sources`. Each execution registers its own source
directory under `target/generated-sources/jjson`. When the reader name or package
changes, the execution removes the obsolete generated source.
Call `CdxReader.read(bytes)` with a UTF-8 byte array. The plugin runs during the
build. The generated application uses `jjson-stream` at runtime.

Version 11 supports strings, objects, and arrays of objects. For the extended
contract below, install the current reactor locally as shown in the example.
Use its version for both the plugin and the runtime.

## Contract format

The plugin accepts a subset of JSON Schema 2020-12. The root must be an
object. Give each object a unique Java type name in `title`. Use `properties`
and `required` for its members. Use boolean `additionalProperties` to allow or
reject other fields. Non-recursive local `$defs` references can name objects.

| Contract type | Java component | Rules |
| --- | --- | --- |
| `string` | `String` | `minLength` and `maxLength` count decoded Unicode code points. |
| `boolean` | `Boolean` | The input must be a JSON boolean. |
| `integer` | `Long` | The value must be integral and fit in a signed 64-bit integer. |
| `number` | `BigDecimal` | The reader converts the JSON decimal directly, without rounding through a double. |
| `object` | Generated record | The object can reference other declared records. |
| `array` | Immutable `List<T>` | Items can be scalar values or objects. Nested arrays are unsupported. |

Use `"type": ["integer", "null"]` to allow explicit JSON null. Scalars,
scalar items and arrays can be nullable. An optional field that is absent
also returns Java null. A required nullable field must appear in the input.
For integers, `1.0` and `1e2` are valid. Fractional values and overflow raise
`JsonReadException`. The Java `BigDecimal` range applies to decimal numbers.

## Bounds

Use a local contract such as this one to validate the selected values while reading.

```json
{
  "title": "Product",
  "type": "object",
  "required": ["id", "name"],
  "properties": {
    "id": {"type": "integer", "minimum": 1},
    "name": {"type": "string", "minLength": 1, "maxLength": 120},
    "tags": {
      "type": "array", "maxItems": 20,
      "items": {"type": "string", "minLength": 1}
    }
  }
}
```

- Set `minimum` and `maximum` to include the endpoints. Use numeric
  `exclusiveMinimum` and `exclusiveMaximum` to exclude them. Integer and
  decimal properties and items use exact comparisons.
- Use `minItems` and `maxItems` to bound the number of array entries.
  A permitted null item counts as one entry. The reader rejects an excess
  item before reading its value.
- Use non-negative Java integers for lengths and item counts. The plugin
  rejects invalid or contradictory bounds when it generates a reader.

Bounds apply to present, non-null values. Use `required` for presence.
With this contract, an empty second tag raises `MIN_LENGTH` at `/tags/1`.
See [reader errors](../jjson-stream/README.md#reader-errors) for the API.

## Scalar choices

Use `enum` to allow a set of values. Use `const` to require one value.
Both keywords apply to scalar properties and scalar array items. The
generated Java component keeps its declared scalar type.

```json
{
  "title": "Order",
  "type": "object",
  "required": ["currency"],
  "properties": {
    "currency": {"type": "string", "const": "EUR"},
    "status": {"type": ["string", "null"], "enum": ["paid", "pending", null]},
    "rates": {"type": "array", "items": {"type": "number", "enum": [0.07, 0.19]}}
  }
}
```

The reader compares decoded strings exactly, including case. Numeric
comparisons ignore decimal scale. For example, `0.070` matches `0.07` and
the returned `BigDecimal` retains its three decimal places. The reader
skips these checks for absent optional fields. An explicit null must be
allowed by the type and every declared restriction.

The generator rejects empty enums, duplicate choices, values of the wrong
type and combinations with no possible value. Each integer choice must
fit in a signed 64-bit integer. If both keywords apply, the constant must
belong to the enum. The reader checks the type and bounds first. A mismatch
then raises `CONST` for a constant or `ENUM` for an enumeration alone.

## Property names

Use a Java identifier as the JSON property name or specify the JJSON
extension `x-java-name`. The extension changes only the record component
name. Use the original JSON key in `required`.

```json
{
  "title": "Component",
  "type": "object",
  "required": ["bom-ref"],
  "properties": {
    "bom-ref": {"type": "string", "x-java-name": "bomRef"},
    "dependsOn": {"type": "array", "items": {"type": "string"}}
  }
}
```

The generated record exposes `bomRef()` and `dependsOn()`. The generator
rejects invalid or duplicate Java names within an object, unsupported
keywords, and unresolved references. Each object can declare up to 254
components. Each object tracks its own required and duplicate members.

The reader checks syntax in skipped fields and rejects duplicate projected
members. The nesting limit is 128 containers. Reader failures raise
`JsonReadException`. Use `getByteOffset()` for the zero-based UTF-8 byte offset.

## Example

The [consumer build](src/it/projection/pom.xml) generates readers for a
CycloneDX identity projection and a settings contract. From the repository
root, install the two modules and run the consumer checks. The script uses the
current reactor version for both modules. The checks include a reader rename
and new package on an incremental build.

```sh
mvn -pl jjson-codegen-maven-plugin,jjson-stream -am -Dgpg.skip=true -Dmaven.javadoc.skip=true install
bash jjson-codegen-maven-plugin/src/it/projection/verify.sh
```

## Benchmark

See the [reader benchmarks](../jjson-benchmarks/README.md) for parsing
measurements and the [SBOM Verifier study](https://grobmeier.solutions/jjson/benchmarks/)
for the complete application workload.
