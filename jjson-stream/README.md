# JJSON Stream

`jjson-stream` is the Java 17 runtime for the [record processor](../jjson-processor/README.md)
and [schema plugin](../jjson-codegen-maven-plugin/README.md). It uses only `java.base`.
Configure either generator at build time and add
`de.grobmeier.json:jjson-stream` as an application dependency.
The [JJSON BOM](../jjson-bom/README.md) manages the runtime version.
Use the same version for the generator.
For [dynamic JSON](#dynamic-json) or [explicit output mappings](#explicit-output-mappings), use Stream alone.

## Standalone record writers

The [generated standalone writer](../jjson-processor/README.md#standalone-record-writers) returns
a UTF-8 byte array or a string. It can also write a complete buffered document to an output stream.
Use version 13.6.0 of the processor and Stream.

## Generated HTTP responses

The [record processor](../jjson-processor/README.md#http-responses) generates Spring MVC converters and Jakarta REST writers.
The generated code calls record accessors directly. It shares the UTF-8 encoder and [value limits](#document-limits) with dynamic JSON.
The writer buffers one compact document before it sends any bytes. Each writer annotation sets its own byte limit.
Use version 13.6.0 for both the processor and Stream.
Each generated adapter remembers a size estimate of up to 64 KiB for the next allocation.
The transport receives a separate array for each response. It can retain the array without affecting later writes.
Stream can reuse one cleared encoding buffer of at most 32 KiB per thread.
The encoder detaches the buffer before it sends the response. Larger buffers remain local to the call.
Dynamic properties share traversal state within one response. The converter keeps no model references between responses.

## Generated readers

Call the generated reader's `read(byte[])` method with UTF-8 JSON. An object
with fixed fields returns a typed record. A [dictionary](../jjson-codegen-maven-plugin/README.md#dynamic-maps)
returns an immutable `Map<String, T>` in input order. An array returns an
immutable `List<T>`.
A permitted null root returns Java null. The reader keeps the input byte
array for the duration of the read and checks JSON syntax in skipped fields.
The default nesting limit is 128 containers. A root object or array counts as one.

Generated record constructors copy maps, including maps inside lists.
If a map permits null values, `map.containsKey(key)` tells you whether
the input included the key. A missing key and an explicit null both
return null from `map.get(key)`.

Use matching plugin and runtime versions when you regenerate a reader.
The 13.6.0 runtime supports [direct field matching](../jjson-codegen-maven-plugin/README.md#matching-field-names)
for generated readers. Older generated readers still use the existing scanner.

## Stream a root array

Regenerate a root-array reader with the 13.6.0 plugin and use the
matching runtime. The generated reader takes a UTF-8 `InputStream` and a
`Consumer` of the same item type as `read(byte[])`. This example uses the
[scores contract](../jjson-codegen-maven-plugin/src/it/projection/src/main/schema/scores.json).

```java
import de.grobmeier.jjson.stream.JsonReadLimits;
import example.generated.ScoresReader;
import java.io.IOException;
import java.io.InputStream;
import java.util.function.Consumer;

class ImportScores {
    static void read(InputStream input, Consumer<Long> accept) throws IOException {
        ScoresReader.forEach(input, JsonReadLimits.DEFAULT, 1024, accept);
    }
}
```

The third argument limits each encoded item to 1,024 bytes here. It must
be positive. Count quotes and whitespace inside an item. Exclude the
array delimiters, separators and whitespace between items.
`ScoresReader.forEach(input, accept)` uses the default read limits and
8 MiB per item. The reader reports `MAX_ITEM_BYTES` at the first excess
byte with the item's JSON Pointer.

The reader can process documents larger than 2 GiB. It starts with a
256-byte input buffer. It grows to 8 KiB on a refill after consuming
256 bytes or when it keeps a split item's prefix. A session can reuse
the larger buffer on later calls. The reader decodes complete items
directly from the input buffer. If an item starts partway through a full
buffer and needs more bytes, the reader can move its prefix to the
start of the buffer and retry once. If the item still spans reads or
needs further validation, a separate buffer holds at most one encoded item.
The existing limit on the number of entries per array still applies.

The reader reuses a character buffer for strings with non-ASCII text
or escapes. The buffer can grow to fit the longest such string and stays
allocated until the read ends. Each returned string owns its contents.
Memory use also depends on the decoded item and any data the consumer retains.

- The caller opens and closes the stream. The reader can read ahead.
- Callbacks run in order on the calling thread after the item passes
  validation and the reader sees a comma or closing bracket. A permitted
  null item produces one callback with Java null. A permitted null root
  or empty array produces no callbacks.
- The reader stops on the first failure. It propagates I/O and consumer
  exceptions unchanged. A missing item, a later invalid value or trailing
  data can fail the call after earlier callbacks. Only successful return
  confirms the entire document. Use a transaction if earlier changes must
  roll back on failure.
- Use `getByteOffsetLong()`, `getLineLong()` and `getColumnLong()` for
  absolute document locations. An `int` getter throws `ArithmeticException`
  if its coordinate exceeds `Integer.MAX_VALUE`.

## Reuse a session

Use a session to reduce buffer allocation across independent streams.
For a single document, the static `forEach` method needs no session.
Both APIs use the same validation, delivery and error rules.

```java
// Inside a method that receives paths and a Consumer<Long> named accept
var session = ScoresReader.newSession(JsonReadLimits.DEFAULT, 1024);
for (var path : paths) {
    try (var input = java.nio.file.Files.newInputStream(path)) {
        session.forEach(input, accept);
    }
}
```

`ScoresReader.newSession()` returns a
`de.grobmeier.jjson.stream.JsonArraySession<Long>` with the default limits
and 8 MiB per encoded item. The two-argument factory fixes the supplied
limits for every call. It rejects null limits and non-positive byte limits.
Generate the reader with the matching 13.6.0 plugin and runtime.

- Use one session per active read. Concurrent calls and calls from the
  session's own callback throw `IllegalStateException` before reading the
  second stream. A later call can use another thread.
- Each call starts at byte zero, line one and column one. Null inputs or
  consumers cause `NullPointerException` before the reader consumes input.
- After success or failure, the session releases the input and consumer.
  The caller closes each stream. The next document needs no reset.
  Values from earlier callbacks stay valid.
- An idle session can retain up to 8 KiB each for input and item bytes,
  4,096 characters each for decoded text and decimals, 16 bytes for
  decimal conversion and bounded nesting state. The session discards
  larger buffers after the call.
- Buffers can contain data from previous documents. Use separate sessions
  across trust boundaries. Discard the session to release its buffers.
  The session needs no close call.

## Decimal values

The reader preserves the value and scale of each JSON number mapped to
`BigDecimal`. It validates the number syntax even when it skips the value.
For coefficients with up to 38 digits and exponents with up to nine
digits, the reader converts the validated digits directly. Larger tokens
use the JDK decimal parser. These thresholds do not limit the input.

## Per-read limits

Regenerate your reader with the matching plugin to use the two-argument
`read` method. Existing binaries can still call `read(bytes)` with the
original defaults.

```java
import de.grobmeier.jjson.stream.JsonReadLimits;
import example.generated.InventoryReader;

// Inside a method that receives UTF-8 bytes
var limits = new JsonReadLimits(16, 4096, 500);
var inventory = InventoryReader.read(bytes, limits);
```

The example permits 16 levels of nesting, 4,096 decoded Unicode code
points per string and 500 entries per array. The immutable limits apply
only to this call. You can reuse the same limits for other readers.

| Constructor argument | Accepted range | Default | Error code |
| --- | --- | --- | --- |
| `maxDepth` | 1 through 128 | 128 | `DEPTH` |
| `maxStringLength` | 0 through `Integer.MAX_VALUE` | `Integer.MAX_VALUE` | `MAX_LENGTH` |
| `maxArrayItems` | 0 through `Integer.MAX_VALUE` | `Integer.MAX_VALUE` | `MAX_ITEMS` |

An invalid argument raises `IllegalArgumentException` when you construct
the limits. Calling `read(bytes)` is equivalent to passing `JsonReadLimits.DEFAULT`.
The stricter of the schema bound and the per-read limit applies.

- Each open record, map or array counts as one level.
- String limits cover keys and values, including skipped text. A Unicode
  escape and its literal character count equally. A surrogate pair counts
  as one code point. The reader checks length before it creates a Java string.
- Each array has its own item count. Null counts as one entry. The reader
  checks the count before it reads the next item, even in a skipped array.

A limit violation raises `JsonReadException`. The byte offset identifies
the opening container, opening quote or first excess item. For an oversized
key, the pointer identifies the enclosing object and omits the key.

These limits leave total input bytes, object member counts and numeric
token lengths unrestricted. To cap the document size, enforce a byte
limit before buffering the input.

## Property presence

For an [annotated record](../jjson-processor/README.md#optional-and-nullable-components),
use `@JsonOptional @JsonNullable JsonField<String> name` to accept all three states below.

The [property flag](../jjson-codegen-maven-plugin/README.md#missing-properties-and-explicit-nulls)
`"x-java-presence": true` changes the selected accessor from `T` to
`de.grobmeier.jjson.stream.JsonField<T>`. The accessor always returns a
wrapper, even when the property is missing.

| JSON input | `isPresent()` | `isNull()` | `value()` |
| --- | --- | --- | --- |
| `{}` | `false` | `false` | `null` |
| `{"name": null}` | `true` | `true` | `null` |
| `{"name": "Ada"}` | `true` | `false` | `"Ada"` |

This example assumes an optional nullable string named `name`. Generated
records also preserve immutable lists inside a `JsonField`. Without the
flag, missing properties and allowed nulls both return Java null.

## Reader errors

Malformed JSON and contract violations raise `JsonReadException`. With a
reader generated by version 12, use the following accessors to handle
errors without parsing message text.

| Method | Result |
| --- | --- |
| `getCode()` | A `JsonReadException.Code` such as `TYPE`, `REQUIRED` or `MAX_ITEMS`. |
| `getPointer()` | A JSON Pointer with original property names and zero-based indices. The root is the empty string. |
| `getByteOffset()` | The zero-based UTF-8 byte position. |
| `getLine()`, `getColumn()` | One-based coordinates. Columns count Unicode code points. CRLF counts as one line break. |
| `getExpectedType()`, `getActualType()` | Contract and input types for a type mismatch. Both return null for other errors. |

For example, if the second component has a boolean where the reader expects
a string, the error code is `TYPE`, the pointer is `/components/1/name` for a
`name` field, and the types are `string` and `boolean`. The pointer escapes
`~` as `~0` and `/` as `~1`. Treat pointers as input data when logging them.

A value outside an `enum` raises `ENUM`. A mismatch with `const` raises
`CONST`, including when the schema declares both keywords. The reader
checks the type and bounds first. The error message omits the rejected
value.

Value errors point to the first byte of the token. A missing member points
to the closing brace and names the missing key. A short array points to the
closing bracket. An excess item points to its first byte. Syntax errors
point to the offending byte or to the input length at end of input.

For byte arrays the runtime scans the input prefix for location information
only on failure. Streaming readers track the document position and combine
it with the location inside the current item.
The exception does not retain the input buffer. Its serialization identifier
is unchanged. Exceptions deserialized from earlier versions retain their
message and offset. Their new object fields are null and their new line and
column fields are zero.

## Benchmark

See the [reader benchmarks](../jjson-benchmarks/README.md) for parsing
measurements and the [SBOM Verifier study](https://grobmeier.solutions/jjson/benchmarks/)
for the complete application workload.

## Dynamic JSON

Use `de.grobmeier.json:jjson-stream:13.6.0` on Java 17 or later. No annotation processor is required.

~~~java
import de.grobmeier.jjson.stream.DynamicJson;
import java.nio.charset.StandardCharsets;
import java.util.Map;

var json = DynamicJson.DEFAULT;
var bytes = "{\"amount\":12.30,\"tags\":[true,null]}".getBytes(StandardCharsets.UTF_8);
Map<String, Object> model = json.readObject(bytes);
model.put("paid", false);
byte[] compact = json.write(model);
String readable = json.pretty().writeString(model);
~~~

`read(byte[])` accepts exactly one UTF-8 JSON value. `read(InputStream)` reads to EOF or one byte past the limit.
It leaves the stream open. Pass UTF-8 bytes to these methods for specific root types.

| Method | Result |
| --- | --- |
| `readObject` | Mutable `Map<String, Object>` in input order |
| `readArray` | Mutable `List<Object>` in input order |
| `readStringMap` | Mutable object with only string or null values |

Strings, booleans and nulls retain their types. Integers use `Integer`, `Long` or `BigInteger` by range.
Decimal points and exponents select `BigDecimal`. The reader preserves exact values and scale within the decimal range.
A round trip can change spelling or the sign of zero. A decimal with scale zero uses an exponent on output.
The reader rejects malformed UTF-8, isolated surrogates and duplicate decoded keys at every level.

## Explicit output mappings

~~~java
import de.grobmeier.jjson.stream.DynamicJson;
import de.grobmeier.jjson.stream.JsonOutputs;
import java.util.List;
import java.util.Map;

record Entry(String name, long minutes, String privateNote) {}

var output = JsonOutputs.builder(DynamicJson.DEFAULT)
        .register(Entry.class, fields -> fields
                .field("label", Entry::name)
                .field("seconds", entry -> Math.multiplyExact(entry.minutes(), 60)))
        .build();
var data = Map.of("entries", List.of(new Entry("Planning", 2, "internal")));
String text = output.writeString(data);
~~~

The result is `{"entries":[{"label":"Planning","seconds":120}]}`.
Registration matches the exact class. Register subclasses and proxies separately.
Only the specified functions run, in declaration order. Null results remain explicit.
Register accessible methods where Java permits direct calls. A function can format a date or calculate a value.
Use thread-safe functions if you share the writer. A function that returns a map exposes every entry in that map.

Both writers accept string-keyed maps, lists, strings, booleans, nulls and standard finite Java numbers.
Use `BigDecimal` for exact decimal values. Cycles, unsupported types and unregistered models cause `IllegalArgumentException`.
Exceptions from field functions propagate to the caller.

## Streaming output

Use `JsonOutputs.streamTo` in 13.6.0 to write large documents in chunks.
Supply an iterator to produce array items on demand. For example, this method takes
an iterator of rows and writes a document with a single array named `rows`.

~~~java
import de.grobmeier.jjson.stream.*;
import java.io.*;
import java.util.*;

class Export {
    record Row(int id, String label) {}

    static void send(Iterator<Row> source, OutputStream destination) throws IOException {
        var config = new DynamicJson(64 << 20, new JsonReadLimits(16, 65536, 100000), 128, 128);
        var output = JsonOutputs.builder(config)
                .register(Row.class, f -> f.field("id", Row::id).field("label", Row::label))
                .build();
        output.pretty().streamTo(Map.of("rows", source), destination);
    }
}
~~~

This example permits 100,000 rows and 64 MiB after escaping and indentation.
Both limits apply. Use a fresh iterator for each write. You can also return an
iterator from a registered field accessor. An exact class registration takes
precedence over iterator handling. The caller manages the source and destination.

The writer uses one buffer of up to 8 KiB per call. The destination must consume
each chunk before its `write` method returns. Copy the supplied bytes if you queue them.
The writer does not flush or close the stream. Memory use also depends on open
containers, duplicate key checks, scalar conversions and the source.

Any error can leave an incomplete document. Discard partial output. To withhold the
download until encoding succeeds, write to a temporary file first. For small
documents, `writeTo` checks the entire value before the first destination write.

## Document limits

Dynamic reads and buffered writes hold a complete document. The same document and
value limits apply to streaming output. Set limits for your concurrency and memory budget.

~~~java
var json = new DynamicJson(8 * 1024 * 1024, new JsonReadLimits(64, 65536, 50000), 1000, 256);
~~~

| Limit | Default |
| --- | ---: |
| UTF-8 document bytes including whitespace | 1,048,576 |
| Nested containers | 128 |
| Decoded code points per key or string | 262,144 |
| Items per array | 65,536 |
| Properties per object | 65,536 |
| Characters per number | 1,024 |

Read errors use `JsonReadException`. Update exhaustive switches over `Code` for `MAX_DOCUMENT_BYTES`, `MAX_PROPERTIES` and `MAX_NUMBER_LENGTH`.
The document byte check takes place before parsing and reports the root. Pointers can contain input data.

`pretty()` selects two spaces per level and LF line endings. Indentation and escaping count towards the output limit.
`writeTo(value, destination)` validates and buffers the whole result before writing. It leaves the destination open.
An I/O error can interrupt transmission. The document limit bounds encoded bytes, not total heap use.
For large root arrays, use a generated reader with `forEach` to process items individually.
