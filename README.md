# JJSON

Declare the fields you need in a Java record. JJSON generates a reader that
checks the JSON and calls your constructor directly. It skips unused values
without building a tree. The generated reader needs only JJSON Stream at runtime.

In Spring MVC or Jakarta REST, select which records JJSON reads and writes.
You can keep Jackson for other types. You can also generate readers from JSON contracts
or use Core to edit a JSON tree.

This software was originally developed for
[Time & Bill](https://timeandbill.de/), a time tracking application.

[Support my work on JSON readers, writers and framework integrations](https://github.com/sponsors/grobmeier) · [Discuss paid support](mailto:cg@grobmeier.de?subject=jjson%20support)

## Modules

- [jjson-bom](jjson-bom/README.md) aligns the versions of the two Java libraries.
- [jjson](jjson/README.md) contains the core JSON model and annotation mapper.
- [jjson-stream](jjson-stream/README.md) is the dependency-free Java 17 runtime
  for generated readers and writers, dynamic JSON and explicit output mappings.
- [jjson-processor](jjson-processor/README.md) generates readers, writers and HTTP adapters
  for Java records at compile time. It requires Java 17 or later.
- [jjson-codegen-maven-plugin](jjson-codegen-maven-plugin/README.md) generates
  typed Java readers from local JSON contracts.

[Installation](https://grobmeier.solutions/jjson/install/) ·
[Core examples](https://grobmeier.solutions/jjson/usage/) ·
[Generated readers](https://grobmeier.solutions/jjson/generated-readers/)

## Maven Coordinates

Starting with 13.0.0, Core, Stream, the Maven plugin and the BOM share one
version. Earlier releases used 0.3.0 for Core and 12 for Stream and the
plugin. The group ID, artifact IDs and Java packages stay the same.

Use version `13.6.0` for all JJSON dependencies and build tools.
The [BOM](jjson-bom/README.md) manages Core and Stream. Specify the version
of the record processor or Maven plugin separately.

Add the core dependency to use the JSON model and annotation mapper.

```xml
<dependency>
  <groupId>de.grobmeier.json</groupId>
  <artifactId>jjson</artifactId>
  <version>13.6.0</version>
</dependency>
```

If you use both libraries, [import the BOM](jjson-bom/README.md) and omit
their individual versions. Set the [code generator](jjson-codegen-maven-plugin/README.md)
version explicitly. Upgrade the plugin and Stream together, then regenerate
your readers with a clean build. New readers can call methods absent from
Stream 12. Check `mvn dependency:tree -Dincludes=de.grobmeier.json` if another
dependency also brings in Stream.

When upgrading from 0.2.0, pass unescaped Java strings and keys to the
object model. Check [numeric setters](jjson/README.md#numeric-properties)
and [number formats](jjson/README.md#decoding-and-escaping) before upgrading.
The legacy `jjson-struts2` adapter ended with version `0.0.12`.

## Read dynamic JSON and write selected fields

Use [DynamicJson](jjson-stream/README.md#dynamic-json) when an object has variable keys.
The only dependency is `jjson-stream`. You can also register the exact fields to write from a record or bean.

~~~java
import de.grobmeier.jjson.stream.DynamicJson;
import de.grobmeier.jjson.stream.JsonOutputs;

record Item(String name, String internalId) {}

var json = DynamicJson.DEFAULT;
var model = json.readObject(utf8);
model.put("item", new Item("example", "local"));
var output = JsonOutputs.builder(json)
        .register(Item.class, f -> f.field("title", Item::name))
        .build();
byte[] response = output.write(model);
~~~

The item contains only `title`. The writer emits all entries of the surrounding map.
Call `output.pretty().write(model)` to indent the response. Both `write` and `writeTo` buffer the whole document.
JJSON 13.6.0 also supports [streaming output](jjson-stream/README.md#streaming-output)
with lazy iterators. A streaming failure can leave partial output.
The [default byte limit](jjson-stream/README.md#document-limits) is 1 MiB.

## Generated readers

### From an existing Java record

Add the [annotation processor](jjson-processor/README.md) to the compiler path.
The processor reads scalars, [nested records and lists](jjson-processor/README.md#nested-records-and-lists).
Components are required and non-null by default.

```java
@GenerateJsonReader
public record Component(@JsonName("bom-ref") String reference, String name, String version) {}
```

Call `ComponentReader.read(utf8)` to return your own `Component`.
Use [Maven](jjson-processor/README.md#maven-configuration) or
[Gradle](jjson-processor/README.md#gradle-configuration) to compile the reader.
Child records can come from compiled dependencies. Ordinary readers need only `jjson-stream` at runtime.

For [standalone output](jjson-processor/README.md#standalone-record-writers), add `@GenerateJsonWriter`
and call `ComponentWriter.write(component)`, `writeString(component)` or `writeTo(component, destination)`.
Use the 13.6.0 processor and Stream for this API, primitive `int`
and [strict long tokens](jjson-processor/README.md#choose-the-integer-type).

To read HTTP requests, add an annotation to the selected root record.

- [`@SpringMvcReader`](jjson-processor/README.md#spring-mvc-request-bodies) generates a converter that you register before Jackson.
- [`@JakartaRestReader`](jjson-processor/README.md#jakarta-rest-request-bodies) generates a Jakarta REST provider.

Reader annotations alone leave responses to your existing writer. To use JJSON
in both directions, add a writer annotation to the response record.

```java
@GenerateJsonReader
@SpringMvcReader(maxBytes = 65_536)
@SpringMvcWriter(maxBytes = 1_048_576)
public record Order(String number) {}
```

With this configuration, one Spring converter reads and writes `Order`.
For Jakarta REST, use `@JakartaRestReader` and `@JakartaRestWriter`.
Each direction has its own byte limit. Both default to 1 MiB.

Use the 13.6.0 processor and Stream runtime for [response writers](jjson-processor/README.md#http-responses). Use a separate response record when
the request contains private fields. JJSON ignores Jackson annotations.

For [typed list responses](jjson-processor/README.md#typed-list-responses-in-spring-mvc),
register the generated list converter for a specific element record.
Use [dynamic object components](jjson-processor/README.md#dynamic-object-components) for JSON maps inside typed responses.
Use version 13.6.0 for both the processor and Stream.

Use [`@JsonOptional` and `@JsonNullable`](jjson-processor/README.md#optional-and-nullable-components)
to permit missing keys and explicit nulls independently. Use `JsonField<T>` to distinguish them in an update.

### From a JSON schema

Choose the fields your application needs in a local contract. The Maven
plugin generates records and a reader that validates the contract while it
reads UTF-8 bytes. The reader parses the syntax of skipped values without
building an object model for them.

Generated readers return records, immutable lists or
[typed maps](jjson-codegen-maven-plugin/README.md#dynamic-maps).
Each root type can allow null. Use [per-read limits](jjson-stream/README.md#per-read-limits)
to restrict nesting, string length and array size, including skipped values.
For update documents,
[track individual properties](jjson-codegen-maven-plugin/README.md#missing-properties-and-explicit-nulls)
to distinguish an omitted property from an explicit null.

A reader for a root array can
[process one item at a time](jjson-stream/README.md#stream-a-root-array)
from an `InputStream`. The caller owns the stream. Each callback receives
a validated value. A later error can still invalidate the document.
For repeated imports, [reuse a session](jjson-stream/README.md#reuse-a-session)
to keep bounded scratch buffers between documents.

See the [plugin guide](jjson-codegen-maven-plugin/README.md) for the contract
subset, Maven configuration, and CycloneDX example. The
[runtime guide](jjson-stream/README.md) describes error codes, JSON Pointers and source locations.

## Reader benchmarks

The optional [JMH module](jjson-benchmarks/README.md) compares generated
JJSON readers with handwritten Jackson Core 2, Jackson Core 3 and DSL-JSON
readers. It checks product array callbacks and two projections of 21 published
CycloneDX documents. It also compares JJSON and Jackson Core 2 on immutable
product lists. The default build excludes the benchmark module.

## SBOM Verifier completeness benchmark

SBOM Verifier's Maven benchmark measures a file read, component identity
conversion, and the completeness rule. On its own release SBOM, JJSON
took 177 µs and allocated 392 kB per check. Jackson streaming took 191 µs
and allocated 385 kB. The standard CycloneDX parser took 3.81 ms and
allocated 6.52 MB. These are local JMH means on arm64 macOS with JDK 21.
All three readers matched 63 completeness outcomes across 21 published SBOMs.

The workload covers selected fields and the completeness rule. Full schema
validation and Maven dependency resolution are outside the measurement.
Run the [consumer example](jjson-codegen-maven-plugin/README.md#example) to
check the generated reader in Maven. See the [study and raw results](https://grobmeier.solutions/jjson/benchmarks/)
for the complete methodology and measurement intervals.

## Build

Use Maven 3.9.6 or later. Replace any Ant build step with the
[core Maven build](jjson/README.md#build-the-core). CI tests the reactor and a separate Maven
consumer on Java 17, 21 and 25. Stream, the processor and the plugin target Java 17.
A separate job builds and tests the core on Java 8.

Run the unit tests on Java 17 or later.

```bash
mvn test
```

The [conformance tests](jjson-codegen-maven-plugin/src/test/java/de/grobmeier/jjson/codegen/JsonConformanceTest.java)
compare JSON syntax and exact decimal values with Jackson Core. They also
read strings that Jackson writes in UTF-8 and escaped forms. The tests use
fixed random seeds. Jackson stays in the build tooling. Generated readers
use only the stream runtime.

Run the [consumer checks](jjson-codegen-maven-plugin/README.md#example)
to compile and exercise generated readers in a separate Maven project.

## Verify packages

Run the following commands at the repository root with Java 17 or later
and Python 3. Maven needs online mode for CycloneDX.

```bash
mvn -B -ntp -Psbom-verifier,compatibility -Dgpg.skip=true clean install
python3 scripts/check-packages.py
bash jjson-codegen-maven-plugin/src/it/projection/verify.sh
bash jjson-codegen-maven-plugin/src/it/compatibility/verify.sh
bash jjson-processor/src/it/records/verify.sh
```

The `compatibility` profile uses japicmp to check public and protected
APIs against Core 0.3.0 and Stream 12. It fails on source or binary
incompatibilities that japicmp detects. See each library’s
`target/japicmp/check-library-api.diff` for the results.

The first consumer imports the BOM and generates fresh readers. The second
compiles against Core 0.3.0, Stream 12 and plugin 12. It runs that bytecode
with the new libraries and checks the values and error location.
The third compares record and schema readers on the same input. It runs without
the processor on the application classpath.

With Gradle 9.8.1 on your path, run `bash jjson-processor/src/it/gradle/verify.sh`
to check [incremental builds](jjson-processor/README.md#incremental-builds).

The `sbom-verifier` profile generates `target/bom.json` and `target/bom.xml`
in the libraries, processor and plugin. SBOM Verifier checks completeness.
The package check compares the component coordinates in both formats with
the POM. It also checks class versions and the licence and notice files
in the binary, source and Javadoc JARs. CI retains each Java job's SBOMs
for 14 days.

To test only the core on Java 8, run the following command.

```bash
mvn -B -ntp -pl jjson -Dmaven.javadoc.skip=true clean package
```

## Release a single version

Use a clean checkout, JDK 17 or later, Maven 3.9.6 or later and a GPG
signing key. Configure the `central` server in Maven settings. Supply
credentials through your credential manager. Run the package and
compatibility checks before preparing the release.

Check that [KEYS](KEYS) contains the public key for the release.
Run `scripts/release.sh help` to see the commands. Use one version for
the whole reactor. Replace `X.Y.Z` with that version.

Run `scripts/release.sh prepare X.Y.Z` to verify the build, commit the POMs
and push the `parent-X.Y.Z` tag. Preparation updates the benchmark parent
reference and advances development to the next patch snapshot.

**Publication is automatic on deployment.** After preparation, run
`scripts/release.sh perform` to build the tag and publish the parent,
BOM, Core, Stream, processor and Maven plugin to Maven Central. The deploy build
excludes benchmarks. The combined command `scripts/release.sh release X.Y.Z`
runs both steps.

Core, Stream, the processor and the plugin each publish a CycloneDX JSON report and an
XML report. Maven checks both reports during `package` before GPG signs
them during `verify`. Each report has a detached `.asc` signature.
The parent and the Maven BOM publish POMs only.

Run `bash scripts/check-release.sh` to test both deployment profiles locally.
The check uses a disposable GPG key and a temporary Maven repository.
It verifies the signatures on all eight installed reports without uploading files.

Use `scripts/release.sh publish-checkout` only to retry deployment from
a verified `target/checkout` after confirming the original upload failed.
Use `scripts/release.sh clean` to remove local Maven release metadata.
It leaves Git commits and tags in place.
