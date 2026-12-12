# JJSON

JJSON is a Java library for working with JSON. It provides a JSON object model,
annotation-based binding, and schema-driven generation of typed JSON readers.

This software was originally developed for
[Time & Bill](https://timeandbill.de/), a time tracking application.

## Modules

- [jjson](jjson/README.md) contains the core JSON model and annotation mapper.
- [jjson-struts2](jjson-struts2/README) contains a legacy Struts 2 result type
  for returning JSON responses.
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
  <version>0.1.10</version>
</dependency>
```

Struts 2 plugin:

```xml
<dependency>
  <groupId>de.grobmeier.json</groupId>
  <artifactId>jjson-struts2</artifactId>
  <version>0.0.12</version>
</dependency>
```

## Generated readers

Choose the fields your application needs in a local contract. The Maven
plugin generates records and a reader that validates the contract while it
reads UTF-8 bytes. The reader parses the syntax of skipped values without
building an object model for them.

See the [plugin guide](jjson-codegen-maven-plugin/README.md) for the contract
subset, Maven configuration, and CycloneDX example. The
[runtime guide](jjson-stream/README.md) describes reader failures and byte offsets.

## CycloneDX benchmark

SBOM Verifier's Maven benchmark measures a file read, component identity
conversion, and the completeness rule. On its own release SBOM, JJSON
took 179 µs and allocated 384 kB per check. Jackson streaming took 196 µs
and allocated 389 kB. The standard CycloneDX parser took 4.66 ms and
allocated 6.53 MB. These are local JMH means on arm64 macOS with JDK 21.
All three readers matched 63 completeness outcomes across 21 published SBOMs.

The workload covers selected fields and the completeness rule. Full schema
validation and Maven dependency resolution are outside the measurement.
Run the [consumer example](jjson-codegen-maven-plugin/README.md#example) to
check the generated reader in Maven. To repeat the timings, follow
`benchmarks/README.md` in the SBOM Verifier checkout that includes the JJSON
adapter and benchmark module.

## Build

Build the reactor with Java 17 and Maven 3.9.6 or later. The core `jjson`
artifact targets Java 8. The runtime and generator modules target Java 17.

```bash
mvn test
```

Release helper:

```bash
scripts/release.sh help
```
