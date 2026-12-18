# JJSON Stream

`jjson-stream` is the Java 17 runtime for readers produced by the
[JJSON Codegen Maven Plugin](../jjson-codegen-maven-plugin/README.md). It uses
only `java.base`. Configure the codegen plugin at build time and add
`de.grobmeier.json:jjson-stream` as an application dependency.

Call the generated reader's `read(byte[])` method with UTF-8 JSON. It returns
typed Java records for the fields declared in the contract. The reader keeps
the input byte array for the duration of the read and checks JSON syntax in
skipped fields. The nesting limit is 128 containers, with a root object at
depth one.

## Reader errors

Malformed JSON and violations of the generated contract raise
`JsonReadException`. Use `getByteOffset()` to find the cursor's zero-based
byte position when the reader failed. Java object serialization preserves
the error message and offset. The exception declares a fixed serialization
identifier with `@Serial`.

## Benchmark

See the [reader benchmarks](../jjson-benchmarks/README.md) for parsing
measurements and the [SBOM Verifier study](https://grobmeier.solutions/jjson/benchmarks/)
for the complete application workload.
