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

## Contract format

The plugin accepts a subset of JSON Schema 2020-12. Use a Java type name as each
object's `title` and a Java identifier as each projected field name. Each
document starts with an object.

- Define objects with `properties` and `required`.
- Use strings and arrays of objects. Either type can allow JSON `null`.
- Limit string length with `maxLength`, which counts Unicode code points.
- Use boolean `additionalProperties` to allow or reject other fields.
- Refer to objects with non-recursive local `$defs` references.

The generator rejects unsupported keywords, unresolved references, and
contracts with more than 31 distinct projected fields. At runtime, a missing
optional field has a Java `null` value. Generated records expose arrays as
immutable lists. The reader validates JSON syntax in
skipped fields and rejects duplicate projected fields. The nesting limit is
128 containers. Reader failures raise `JsonReadException`. Use
`getByteOffset()` to retrieve the zero-based UTF-8 byte offset.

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

See the [CycloneDX benchmark](../README.md#cyclonedx-benchmark) for the measured
completeness workload and the Maven benchmark location.
