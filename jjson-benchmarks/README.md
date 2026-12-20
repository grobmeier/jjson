# JJSON reader benchmarks

This optional module compares generated readers with handwritten Jackson Core
streaming readers. A separate benchmark measures the cost of validation with
two generated readers. The module builds against the current reactor.
The default Maven build and release exclude it.

## Run locally

Use Maven 3.9.6 or later and JDK 17 or later. Use JDK 21 to compare with the
original measurements. Run these commands from the JJSON root.

```bash
mvn -Pbenchmarks -pl jjson-benchmarks -am -Dmaven.javadoc.skip=true clean package
bash jjson-benchmarks/run.sh --check
bash jjson-benchmarks/run.sh
```

The readers use the published CycloneDX files listed in [fixtures.sha256](fixtures.sha256).
They check the default Maven cache under `~/.m2/repository`. Set
`JJSON_FIXTURES` to an alternative directory with the same layout.
If files are missing, run the following command after the build.
It downloads missing files from Maven Central into `target/fixtures`.
A clean build removes that directory.

```bash
bash jjson-benchmarks/fetch-fixtures.sh
```

The check compares the generated and handwritten records for every input.
It verifies SHA-256 digests and the expected graph totals. Each JMH fork
performs the same checks before timing. A mismatch stops the run.

## Product arrays

Run the array comparison after the Maven build. It needs no external files.

```bash
bash jjson-benchmarks/run.sh 'benchmark.ProductArrays.*'
```

Each operation reads one preloaded UTF-8 array. Compare `jjson` with
`jackson` for immutable lists. Compare `streamJjson` with `streamJackson`
for callbacks. Each streaming operation opens a fresh `ByteArrayInputStream`
and sends each record to a JMH blackhole. Each record contains a long ID,
a name and an exact decimal price. Before timing, each fork compares all
four ordered results with independently constructed records.

| Workload | Products | Input |
| --- | ---: | --- |
| `SINGLE` | 1 | One short ASCII name and a two-decimal price |
| `ASCII` | 1,000 | The same fields with sequential IDs |
| `UNICODE` | 1,000 | Accented, Japanese and supplementary characters |
| `ESCAPED` | 1,000 | The same names as `UNICODE` with JSON escapes |
| `DECIMAL` | 1,000 | A long decimal price with an exponent |
| `WIDE` | 1,000 | 32 additional array fields per product to skip |
| `LARGE` | 100,000 | The same shape as `ASCII` |

Use `-p workload=UNICODE,ESCAPED` to select a pair. The two encodings
produce the same records from different byte counts. Compare time and
allocation per document. Only the list methods retain the full result.
All methods cover valid fixture inputs and exclude file access and setup.

## Check streams larger than 2 GiB

Run this separate check from the JJSON root after the benchmark build.
It generates the input lazily and needs no fixture files.

```bash
classpath='jjson-benchmarks/target/classes:jjson-benchmarks/target/dependency/*'
for mode in jjson jackson late-error; do
  java -Xms32m -Xmx32m -cp "$classpath" benchmark.LargeArrayCheck "$mode"
done
```

The valid array contains 32,769 products. Each of the first 32,768 has
a 64 KiB ASCII string to skip. The check verifies the first callback
before the end of the input, the number of records and every value.
`late-error` checks how JJSON reports an invalid final item after 2 GiB.
The times include JVM class loading and initialisation during the read.
Use these runs to check bounded memory and delivery. Use JMH for timing
comparisons after warmup.

## Product validation

Run this comparison without downloading the CycloneDX fixtures.

```bash
bash jjson-benchmarks/run.sh 'benchmark.Validation.*'
```

One operation reads a preloaded 99,800-byte catalogue with 1,000 products.
Both generated readers check types, required fields and unexpected keys.
Compare `typed` with `validated` to measure the additional checks on valid
data. The [typed contract](src/main/schema/products.json) and the
[validation contract](src/main/schema/validated-products.json) produce the
same fields. The validation reader checks numeric bounds, string lengths,
list sizes, the currency constant and the set of permitted status values.

The two failure cases replace one price of 9.99 with 0.00. `invalidFirst`
fails in the first product. `invalidLast` fails in the last product. Each
measurement includes parsing up to the failure, constructing the exception
and finding its location. Neither case measures exception handling alone.

Before timing, each fork compares all six fields of every product and checks
the error code, pointer and UTF-8 byte offset for both failures. It also
checks rejection of an invalid currency and status outside the timed methods.
The `--check` command runs these checks and the CycloneDX comparisons.

## CycloneDX results

- `jjson` and `jackson` read the document format, specification version,
  project identity and top-level component identities.
- `graphJjson` and `graphJackson` read the numeric document version, project
  and component identities including `bom-ref`, and ordered dependency targets.
  The 21 documents contain 162 top-level components, 183 dependency entries
  and 308 directed edges.
- `verifier` processes one SBOM Verifier 0.3.1 file per operation.
  `corpus` processes all 21 files per operation, including that verifier file.

Each method starts with preloaded UTF-8 bytes and returns the same record
types for the corresponding projection. The readers can differ in their
handling of invalid input. The comparison covers these valid fixtures and
excludes file access, Maven resolution, component conversion, schema-wide
validation and execution of SBOM Verifier rules.

JMH runs two JVM forks per case. Each fork uses a 256 MiB heap, four warmup
iterations and six measurement iterations of 700 ms each. Compare
`avgt` in microseconds per operation and `gc.alloc.rate.norm` in bytes per
operation. Inspect individual forks and confidence intervals before drawing
conclusions. Each run replaces `jjson-benchmarks/target/results.json`.

To run only the graph comparison on the corpus, use the following command.

```bash
bash jjson-benchmarks/run.sh 'benchmark.Readers.graph.*' -p workload=corpus
```
