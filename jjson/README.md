# jjson

`jjson` is the core JJSON library. It is a small Java JSON library with a JSON
object model, a parser, and annotation-based POJO mapping.

This software was originally developed for
[Time & Bill](https://timeandbill.de/), a time tracking application. The core
artifact targets Java 8. For schema-generated readers on Java 17, see the
[JJSON Codegen Maven Plugin](../jjson-codegen-maven-plugin/README.md).

## Maven Coordinates

Core now shares the reactor version. This example uses a locally installed
snapshot. For a released build, specify its published version. If you import
the [JJSON BOM](../jjson-bom/README.md), omit the dependency version.

```xml
<dependency>
  <groupId>de.grobmeier.json</groupId>
  <artifactId>jjson</artifactId>
  <version>13.0.0-SNAPSHOT</version>
</dependency>
```

## Build the core

Use Maven 3.9.6 or later and JDK 8 or later. Run this command from the
repository root in place of the old Ant build.

```bash
mvn -B -ntp -pl jjson -Dmaven.javadoc.skip=true clean package
```

Maven runs the core tests and writes the library to
`jjson/target/jjson-<version>.jar`. The library targets Java 8.

## Features

- Use annotations to create JSON strings from objects.
- Map JSON strings into POJOs.
- Create a Java JSON object model from a JSON string.
- Create a JSON string from the Java JSON object model.

The core library uses only the Java standard library at runtime.

## Decode JSON Into A POJO

```java
JSONAnnotationDecoder decoder = new JSONAnnotationDecoder();
AnnotatedSetTestClass result =
    decoder.decode(AnnotatedSetTestClass.class, "{\"test1\":\"OK\"}");
```

`result.getTest1()` returns `OK`.

### Numeric properties

For each numeric property, provide one public instance setter with one
argument. The decoder now calls that setter. A missing, overloaded or
unsupported setter raises `JSONException`. A JSON null leaves the default
value unchanged.

- The decoder accepts `byte`, `short`, `int`, `long` and their wrappers only
  when the value fits exactly. For example, `1e2` maps to the integer 100.
- Use `BigDecimal` to preserve decimal precision. A `Number` setter receives
  a `BigDecimal`. A `BigInteger` setter requires integer syntax without a
  fraction or exponent.
- The decoder rounds `float` and `double` values to the target precision.
  It raises `JSONException` on overflow or if a nonzero value rounds to zero.
  The same rules apply to `Float` and `Double`.

These rules apply to scalar properties. The legacy list and array mapper
supports string elements only.

## Encode A POJO To JSON

```java
AnnotatedTestClass value = new AnnotatedTestClass();
JSONAnnotationEncoder encoder = new JSONAnnotationEncoder();
String json = encoder.encode(value);
```

The class must have `@JSON` at class level. Fields or methods that should be
included in the JSON output must also be annotated with `@JSON`. Fields should be
public or have matching getter methods.

The encoder formats `java.util.Date` with `dd.MM.yyyy HH:mm:ss` by default.
Use `@JSON(dateFormat = "yyyy-MM-dd")` to override the pattern on a property.
Each call uses a separate formatter with the JVM's default locale and time zone.

## Object API

Create JSON manually:

```java
JSONObject object = new JSONObject();
object.put("mykey", new JSONString("myvalue"));
String json = object.toJSON();
```

This returns:

```json
{"mykey":"myvalue"}
```

Parse JSON into the object model:

```java
JSONDecoder decoder = new JSONDecoder("{\"key\":\"value\",\"key2\":{\"key3\":\"value2\"}}");
JSONValue result = decoder.decode();
String json = result.toJSON();
```

### Decoding and escaping

Pass Java text to `JSONString` and to object keys. Remove any manual JSON
escaping before you call these APIs. The decoder converts escapes to Java
characters. The serializer escapes keys and values once. For standard JSON
numbers, `JSONNumber.getValue()` preserves the input text, including decimal
scale, exponents and negative zero.

Since 0.3.0, `new JSONNumber(text)` requires exactly one JSON number.
It throws `NumberFormatException` for null, surrounding whitespace or
invalid number syntax. The floating-point constructors reject NaN and
infinity with the same exception.

`decode()` reads one complete value. Invalid syntax and trailing data raise
`IllegalArgumentException` with a zero-based character position.
`JSONAnnotationDecoder` wraps this exception in `JSONException`.
The legacy decoder still accepts trailing commas, case-insensitive literals,
a leading plus sign and decimals such as `.5`. It writes `+2` as `2` and
`.5` as `0.5`.

The default nesting limit is 128 containers. Use `new JSONDecoder(json, maxDepth)`
to supply a positive limit. The root object or array counts as depth one.
Exceeding the limit raises `JSONDepthLimitException`. `JSONAnnotationDecoder`
reports it as the cause of `JSONException`.

`JSONDepthLimitException` keeps the serialization identifier from JJSON 0.1.9
so Java object streams written by that release remain readable.

## Project Status

The Java JSON ecosystem is mature. Jackson, Gson, Moshi, Jakarta JSON-B, and
Jakarta JSON-P are better choices for most new projects.

JJSON can still be useful for small legacy Java projects, existing users of the
`de.grobmeier.json:jjson` coordinates, and applications that need a compact JSON
object model with stable historical behavior.
