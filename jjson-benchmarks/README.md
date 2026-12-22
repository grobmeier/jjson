# JJSON reader benchmarks

This optional module compares generated JJSON readers with handwritten
Jackson Core and DSL-JSON streaming readers. A separate benchmark measures
the cost of validation with two generated readers. The module builds
against the current reactor. It inherits the same version as the runtime and
plugin. The default build excludes it. Maven skips installation and deployment
of the benchmark module.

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

## Record and schema readers

Run this comparison after the benchmark build. It needs no external files.

```bash
bash jjson-benchmarks/run.sh 'benchmark.RecordReaders.*'
bash jjson-benchmarks/run.sh 'benchmark.NestedRecordReaders.*'
bash jjson-benchmarks/run.sh 'benchmark.UpdateReaders.*'
```

Each operation reads one preloaded UTF-8 object and returns one record.
The flat comparison uses one component.
Both readers extract `bom-ref`, `name` and `version` and skip a nested licence array.
The `record` method returns an [application record](src/main/java/benchmark/Component.java).
The `schema` method returns a record generated from [the matching schema](src/main/schema/component.json).
The setup checks all three values before timing. The benchmark reports nanoseconds
and allocated bytes per object.

The [nested comparison](src/main/java/benchmark/NestedRecordReaders.java) reads
one synthetic document with metadata and 64 components. Each component has a
reference and a list of tags. Every fourth list is empty. The readers skip
licence details. Setup checks the metadata, references and tags against the
expected document. The benchmark reports microseconds and allocated bytes
per document.

The [update comparison](src/main/java/benchmark/UpdateReaders.java) measures
four inputs separately. The `tags` key is absent or contains null, an empty list
or a two-item list. Both readers return a `JsonField<List<String>>` for that key.
Setup checks the presence flag and value before timing. The benchmark reports
nanoseconds and allocated bytes per update. All three comparisons exclude
compilation and file I/O.

## Product arrays

Run the array comparison after the Maven build. It needs no external files.

```bash
bash jjson-benchmarks/run.sh 'benchmark.ProductArrays.*'
```

Each operation reads one preloaded UTF-8 array. The list benchmarks
compare `jjson` with `jackson` (Jackson Core 2). The callback benchmarks
compare the following readers.

| Method | Reader |
| --- | --- |
| `streamJjson` | Fresh generated JJSON reader |
| `streamJjsonSession` | One generated JJSON session per benchmark thread |
| `streamJackson` | Jackson Core 2.21.7 |
| `streamJackson3` | Jackson Core 3.3.1 |
| `streamDslJson` | DSL-JSON 2.1.0 |

Each callback operation opens a fresh `ByteArrayInputStream` and sends
each product to a JMH blackhole. Jackson reuses a factory and creates a
parser per document. DSL-JSON reuses a reader per benchmark thread and
binds it to each stream with `process`. The JJSON session benchmark excludes
session creation. Setup checks two consecutive reads using the same session.
The comparison covers these streaming APIs on valid inputs. It does
not measure object mapping with Jackson Databind or DSL-JSON code generation.

Before timing, each fork compares the ordered results with independent
expected records. Each record contains a long ID, a name and a price.
The check uses `BigDecimal.equals` so both the price and its scale must
match. To compare decimal workloads with two controls, run the following
command.

```bash
bash jjson-benchmarks/run.sh 'ProductArrays.stream(Jjson|Jackson3|DslJson)$' -p workload=DECIMAL,MIXED,ASCII,SINGLE
```

| Workload | Products | Input |
| --- | ---: | --- |
| `SINGLE` | 1 | One short ASCII name and a two-decimal price |
| `ASCII` | 1,000 | The same fields with sequential IDs |
| `UNICODE` | 1,000 | Accented, Japanese and supplementary characters |
| `ESCAPED` | 1,000 | The same names as `UNICODE` with JSON escapes |
| `DECIMAL` | 1,000 | The same 26-digit coefficient with a negative exponent |
| `MIXED` | 1,000 | Eight prices in rotation, including signed zero, trailing zeros, exponents and large coefficients |
| `SHUFFLED` | 1,000 | The six orders of the three ASCII fields in rotation |
| `SPACED` | 1,000 | The ASCII fields with spaces before and after each colon |
| `WIDE` | 1,000 | 32 additional fields per product, each with the value `[true,null]` |
| `WIDE_VARIED` | 1,000 | 32 additional fields per product with booleans, nulls, numbers, escaped UTF-8 strings, objects and arrays |
| `WIDE_STRINGS` | 1,000 | 32 extra ASCII strings with short names, long text and JSON escapes |
| `WIDE_UTF8` | 1,000 | 32 extra strings with two-, three- and four-byte UTF-8 characters and escapes |
| `WIDE_ARRAYS` | 1,000 | 32 extra arrays with mixed scalars and nested containers |
| `ALTERNATING` | 1,000 | Odd products have no extra fields. Even products have the 32 fields from `WIDE_VARIED`. |
| `IRREGULAR` | 1,000 | Each product has the first 0 to 32 extra fields from `WIDE_VARIED`. A fixed seed controls the counts. |
| `REPEATED` | 1,000 | All names contain `Standard`. IDs remain unique. |
| `REPEATED_UTF8` | 1,000 | All names contain `Café 東京 🍎`. IDs remain unique. |
| `EMPTY` | 1,000 | All names are empty strings. |
| `LARGE` | 100,000 | The same shape as `ASCII` |

The last three wide workloads use the same extra keys as `WIDE_VARIED`.
Only the values change. Compare readers within a row because document
sizes differ. To measure how each reader skips these fields, run this command.

```bash
bash jjson-benchmarks/run.sh 'ProductArrays.stream(Jjson|Jackson3|DslJson)$' -p workload=WIDE,WIDE_VARIED,WIDE_STRINGS,WIDE_UTF8,WIDE_ARRAYS
```

To compare variable widths and selected strings, run this command.
Use `ASCII` and `UNICODE` as controls with unique names.

```bash
bash jjson-benchmarks/run.sh 'ProductArrays.stream(Jjson|JjsonSession|Jackson3|DslJson)$' -p workload=ALTERNATING,IRREGULAR,REPEATED,REPEATED_UTF8,EMPTY,ASCII,UNICODE
```

To compare allocation and time for fresh and reused readers, run this command.

```bash
bash jjson-benchmarks/run.sh 'ProductArrays.stream(Jjson|JjsonSession|Jackson3|DslJson)$' -p workload=SINGLE,ASCII,WIDE_VARIED
```

To compare compact field names with other orders and the fallback scanner,
run this command. JJSON creates a fresh reader for every document.

```bash
bash jjson-benchmarks/run.sh 'ProductArrays.stream(Jjson|Jackson3|DslJson)$' -p workload=ASCII,SHUFFLED,SPACED
```

Use `-p workload=WIDE,WIDE_VARIED` to compare two sets of skipped fields.
Both keep the same three product fields. The extra names in `WIDE_VARIED`
start with the same letter as `id`. Each document has a different byte
count, so compare readers within each workload.

Use `-p workload=UNICODE,ESCAPED` to select a pair. The two encodings
produce the same records from different byte counts. Compare time and
allocation per document. Only the list methods retain the full result.
All methods cover valid fixture inputs and exclude file access and setup.

## Check streams larger than 2 GiB

Run this separate check from the JJSON root after the benchmark build.
It generates the input lazily and needs no fixture files.

```bash
classpath='jjson-benchmarks/target/classes:jjson-benchmarks/target/dependency/*'
for mode in jjson jackson late-error session session-late-error; do
  java -Xms32m -Xmx32m -cp "$classpath" benchmark.LargeArrayCheck "$mode"
done
```

The valid array contains 32,769 products. Each of the first 32,768 has
a 64 KiB ASCII string to skip. The check verifies the first callback
before the end of the input, the number of records and every value.
`late-error` checks how JJSON reports an invalid final item after 2 GiB.
The two session modes repeat the success and late failure checks. Each
mode then uses the same session to check that the next document starts
with fresh coordinates.
The times include JVM class loading and initialisation during the read.
Use these runs to check bounded memory and delivery. Use JMH for timing
comparisons after warmup.

## Decimal conversion and skipped numbers

Each operation reads an in-memory array of 1,000 numbers with a fresh
JJSON cursor. The `read` method passes each exact `BigDecimal` to JMH.
The `skip` method validates each token without constructing a decimal.
Both methods check separators and the end of the document. These
measurements exclude field matching, record construction and stream I/O.

`SHORT` covers integers and short fractions. `EXPONENT` includes signed
exponents and trailing zeros. `LONG` includes coefficients beyond the
range of a signed long and values with more than 38 digits.
Setup compares every decoded value and scale with the JDK constructor.

```bash
bash jjson-benchmarks/run.sh 'benchmark.Numbers.*'
```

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

## CycloneDX comparisons

### Streaming component records

```bash
bash jjson-benchmarks/run.sh 'ComponentArrays.*'
```

Setup reads all 21 verified documents. It copies each top-level component
object byte for byte into a single root array. The resulting 403,073-byte
array contains 162 records. Record sizes, field order, nested data and
whitespace inside each object come from the original documents.

Each operation reads the array from a fresh stream and delivers each
component to a JMH blackhole. The projection selects `type`, `group`, `name`,
`version` and `scope`. This schema describes the fixtures only. Setup checks
all values and their order against the generated byte-array reader.
The timed methods compare static JJSON, a reusable JJSON session,
Jackson 3 and DSL-JSON.

### Whole documents

The identity projection reads the format, specification version, project
identity and top-level component identities. The graph projection reads the
numeric document version, project and component identities including
`bom-ref`, and ordered dependency targets.

| Reader | Identities | Graph |
| --- | --- | --- |
| Generated JJSON | `jjson` | `graphJjson` |
| Jackson Core 2 | `jackson` | `graphJackson` |
| Jackson Core 3 | `jackson3` | `graphJackson3` |
| DSL-JSON | `dslJson` | `graphDslJson` |

Jackson 3 and DSL-JSON use the same handwritten projection logic with
separate token readers. Jackson 3 opens a parser for each file. DSL-JSON
binds a reader to each byte array and reuses it on the same thread.
Before timing, each fork checks that all four readers produce equal
records, including the order of the dependency targets.

- `verifier` processes one SBOM Verifier 0.3.1 file per operation.
- `corpus` processes all 21 files per operation, including that verifier file.
  It contains 162 top-level components, 183 dependency entries and
  308 directed edges. Each score covers the entire corpus.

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

To compare JJSON, Jackson 3 and DSL-JSON on both projections, run this command.

```bash
bash jjson-benchmarks/run.sh 'Readers.(jjson|jackson3|dslJson|graphJjson|graphJackson3|graphDslJson)$' -p workload=corpus
```

To run only the graph comparison on the corpus, use the following command.

```bash
bash jjson-benchmarks/run.sh 'benchmark.Readers.graph.*' -p workload=corpus
```
