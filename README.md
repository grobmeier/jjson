# JJSON

JJSON is a Java library for working with JSON. It provides a JSON object model,
annotation-based binding, and schema-driven generation of typed JSON readers.

This software was originally developed for
[Time & Bill](https://timeandbill.de/), a time tracking application.

## Modules

- [jjson](jjson/README.md) contains the core JSON model and annotation mapper.
- [jjson-stream](jjson-stream/README.md) is the dependency-free Java 17 runtime
  for generated readers.
- [jjson-codegen-maven-plugin](jjson-codegen-maven-plugin/README.md) generates
  typed Java readers from local JSON contracts.

## Maven Coordinates

Core library:

```xml
<dependency>
  <groupId>de.grobmeier.json</groupId>
  <artifactId>jjson</artifactId>
  <version>0.2.0</version>
</dependency>
```

The legacy `jjson-struts2` adapter ended with version `0.0.12`.

## Generated readers

Choose the fields your application needs in a local contract. The Maven
plugin generates records and a reader that validates the contract while it
reads UTF-8 bytes. The reader parses the syntax of skipped values without
building an object model for them.

In this checkout, generated readers return records, immutable lists or
[typed maps](jjson-codegen-maven-plugin/README.md#dynamic-maps).
Each root type can allow null. Use [per-read limits](jjson-stream/README.md#per-read-limits)
to restrict nesting, string length and array size, including skipped values.
For update documents,
[track individual properties](jjson-codegen-maven-plugin/README.md#missing-properties-and-explicit-nulls)
to distinguish an omitted property from an explicit null.

See the [plugin guide](jjson-codegen-maven-plugin/README.md) for the contract
subset, Maven configuration, and CycloneDX example. The
[runtime guide](jjson-stream/README.md) describes error codes, JSON Pointers and source locations.

## Reader benchmarks

The optional [JMH module](jjson-benchmarks/README.md) compares generated
readers and handwritten Jackson streaming code on the same preloaded bytes.
It checks both component identities and ordered dependency graphs against
21 published CycloneDX files. The default build excludes the module.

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

Build the reactor with Java 17 and Maven 3.9.6 or later. The core `jjson`
artifact targets Java 8. The runtime and generator modules target Java 17.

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

Release helper:

```bash
scripts/release.sh help
```
