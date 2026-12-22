# JJSON Codegen Maven Plugin

This plugin generates records and readers from JSON schemas.
For existing Java records, including records with lists, use the [record processor](../jjson-processor/README.md).

Use Java 17 and Maven 3.9.6 or later. Add [jjson-stream](../jjson-stream/README.md)
as a dependency.
Add the plugin with a `generate` execution. Set the plugin and runtime to the
same version. This example uses a locally installed snapshot. If you import
the [JJSON BOM](../jjson-bom/README.md), omit the version on the dependency
and keep the version on the plugin.

```xml
<properties>
  <jjson.version>13.0.1-SNAPSHOT</jjson.version>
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

After an upgrade, regenerate readers with a clean build.

## Matching field names

Regenerate the reader to enable direct field matching. For objects with up to eight declared
properties, the reader can compare a quoted key such as `"price"` in
one eight-byte load. The name must contain one to six printable ASCII
characters and require no JSON escapes.

The reader checks the colon separately, so spaces around it are allowed.
If all declared names qualify and the schema permits extra fields, the
reader can skip an unmatched plain ASCII name of up to seven bytes.
It still validates the value. The normal scanner handles escaped names,
longer names and short input windows. Both paths enforce the same limits
and duplicate checks.
Fields can appear in any order.

## Contract format

The plugin accepts a subset of JSON Schema 2020-12. The root can be an
object or an array. For objects with fixed fields, give each record a
unique Java type name in `title`. Use `properties` and `required` for its
members. Use boolean `additionalProperties` to allow or reject other fields.
Non-recursive local `$defs` references can name records.

| Contract type | Java component | Rules |
| --- | --- | --- |
| `string` | `String` | `minLength` and `maxLength` count decoded Unicode code points. |
| `boolean` | `Boolean` | The input must be a JSON boolean. |
| `integer` | `Long` | The value must be integral and fit in a signed 64-bit integer. |
| `number` | `BigDecimal` | The reader converts the JSON decimal directly, without rounding through a double. |
| `object` with fixed fields | Generated record | The object can reference other declared records. |
| `object` with a schema in `additionalProperties` | Immutable `Map<String, T>` | Values can be scalars or records. |
| `array` | Immutable `List<T>` | Items can be scalar values or objects. Nested arrays are unsupported. |

To allow explicit JSON null, pair a type with `"null"` in either order.
This works for scalars, objects, arrays and their items. For a local
`$ref`, declare nullability on the object in `$defs`. The reader checks the
required members of an object only when it reads a non-null object.
A required nullable property must still appear in its parent object.

For integers, `1.0` and `1e2` are valid. Fractional values and overflow raise
`JsonReadException`. The Java `BigDecimal` range applies to decimal numbers.

## Dynamic maps

Use a map when the input supplies the keys and each value follows the same
schema. This [versions contract](src/it/projection/src/main/schema/versions.json)
accepts a null root or a dictionary of non-empty strings.

```json
{
  "type": ["object", "null"],
  "additionalProperties": {"type": "string", "minLength": 1}
}
```

```java
byte[] input = """
        {"@scope/lib":"1.0","core":"2.1"}
        """.getBytes(StandardCharsets.UTF_8);
Map<String, String> versions = VersionsReader.read(input);
String version = versions.get("@scope/lib");
```

The reader preserves input order. It decodes keys before checking for
duplicates. A repeated key raises `DUPLICATE` at the second key, even if the
first value was null. An empty version for `@scope/lib` raises `MIN_LENGTH`
at `/@scope~1lib`.

- Declare a map at the root, in a record property or as an array item.
  The optional map title is descriptive. It creates no Java class.
- Set nullability on the map and its values separately. When values can be
  null, use `containsKey` to distinguish a missing entry from a null value.
  Use `x-java-presence` on a declared property to track the map itself.
- Use scalars, inline records or local record references as values.
  The plugin rejects direct array and map values. It also rejects
  `properties` or `required` alongside a schema in `additionalProperties`.

See the [inventory](src/it/projection/src/main/schema/inventory.json) and
[prices](src/it/projection/src/main/schema/prices.json) examples for
nullable record values and arrays of maps.

## Root arrays

With this [scores contract](src/it/projection/src/main/schema/scores.json),
a reader named `ScoresReader` returns an immutable `List<Long>`.

```json
{
  "type": "array",
  "minItems": 1,
  "maxItems": 3,
  "items": {"type": "integer", "minimum": 0, "enum": [0, 5, 10]}
}
```

For input `[5, 2]`, the error code is `ENUM` and the JSON Pointer is `/1`.
The [contacts contract](src/it/projection/src/main/schema/contacts.json)
shows how to allow both a null array and null object items. An empty array
returns an empty list when the bounds allow it. For a nullable root object
or array, JSON null returns Java null. The reader rejects trailing input
after any root value.

To process one item at a time, build and install this checkout with
`mvn -Dgpg.skip=true clean install`. Set both the plugin and runtime to
`13.0.1-SNAPSHOT` and regenerate the reader. Version 12 supports
the list API. The new `forEach` overloads apply only to root arrays.

```java
try (var input = java.nio.file.Files.newInputStream(path)) {
    ScoresReader.forEach(input, score -> System.out.println(score));
}
```

For `[5, 2]`, this code prints `5` before the reader reports `ENUM` at
`/1`. See [streaming limits and delivery](../jjson-stream/README.md#stream-a-root-array)
and the [consumer tests](src/it/projection/src/test/java/example/StreamingTest.java).

Root-array readers also generate `newSession()` and
`newSession(JsonReadLimits limits, int maxItemBytes)`. Both return a
`JsonArraySession<T>` with the same item type as the callback. Use
`session.forEach(input, consumer)` for each independent document.
The [session guide](../jjson-stream/README.md#reuse-a-session) explains
ownership, fixed limits and buffer retention.

## Missing properties and explicit nulls

By default, an absent optional property and an allowed JSON null both
produce Java null. Set `"x-java-presence": true` on a property to generate a
`JsonField<T>` accessor for that property. The flag must be a boolean.
It is valid only on object properties, including properties with a `$ref`.
Omit the flag or set it to `false` to keep the ordinary accessor.

This example uses the [patch contract](src/it/projection/src/main/schema/patch.json).
The property name in JSON is `display-name`. The Java accessor is `displayName()`.

```json
{
  "type": ["string", "null"],
  "minLength": 1,
  "x-java-name": "displayName",
  "x-java-presence": true
}
```

For a non-null patch, the application can leave the name unchanged, clear
it or replace it.

```java
JsonField<String> name = patch.displayName();
if (name.isPresent()) {
    profile.setDisplayName(name.value()); // Explicit null clears the name.
}
```

See the [three field states](../jjson-stream/README.md#property-presence).
The flag does not change validation. For example, the reader still rejects a
missing required property and a duplicate property after an explicit null.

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
keywords, and unresolved references. Each record can declare up to 254
components. Each record tracks its own required and duplicate members.

The reader checks syntax in skipped fields and rejects duplicate projected
members. The default nesting limit is 128 containers. Pass
[per-read limits](../jjson-stream/README.md#per-read-limits) to
`read(bytes, limits)` to restrict depth, string length and array size.
These limits also cover skipped values. Reader failures raise
`JsonReadException`. Use `getByteOffset()` for the zero-based UTF-8 byte offset.

## Example

The [consumer build](src/it/projection/pom.xml) generates readers for a
CycloneDX identity projection, settings, a patch document, root arrays
and maps. From the repository root, install the reactor and run the
consumer checks. The script uses the current version for the BOM and
plugin. The checks cover [per-read limits](src/it/projection/src/test/java/example/ReadLimitsTest.java)
and a reader rename with a new package on an incremental build.

```sh
mvn -Dgpg.skip=true -Dmaven.javadoc.skip=true install
bash jjson-codegen-maven-plugin/src/it/projection/verify.sh
```

## Benchmark

See the [reader benchmarks](../jjson-benchmarks/README.md) for parsing
measurements and the [SBOM Verifier study](https://grobmeier.solutions/jjson/benchmarks/)
for the complete application workload.
