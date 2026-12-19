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

[Installation](https://grobmeier.solutions/jjson/install/) ·
[Core examples](https://grobmeier.solutions/jjson/usage/) ·
[Generated readers](https://grobmeier.solutions/jjson/generated-readers/)

## Maven Coordinates

The core uses a separate version from the parent, runtime and plugin.
For the published core `0.2.0`, use version `11` of both `jjson-stream`
and `jjson-codegen-maven-plugin` if you also generate readers.
The plugin and runtime inherit the parent version. When building locally,
use the version from the root POM for both modules.

Add the core dependency to use the JSON model and annotation mapper.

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
