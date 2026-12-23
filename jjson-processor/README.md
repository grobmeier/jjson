# Generate JSON readers, writers and HTTP adapters for Java records

Use Java 17 or later. Annotate a record in your application.
The compiler generates the selected classes in the same package.
You need no schema file or Maven code generation plugin.

```java
package example;

import de.grobmeier.jjson.annotation.GenerateJsonReader;
import de.grobmeier.jjson.annotation.JsonName;

@GenerateJsonReader
public record Component(
        @JsonName("bom-ref") String reference,
        String name,
        String version) {}
```

Read a UTF-8 object with the generated class.

```java
byte[] utf8 = """
        {"version":"1","extra":[{"active":true}],"bom-ref":"c1","name":"lib"}
        """.getBytes(java.nio.charset.StandardCharsets.UTF_8);

Component component = ComponentReader.read(utf8);
System.out.println(component.reference()); // c1
```

The reader calls your canonical constructor directly in component order.
Exceptions from that constructor propagate unchanged. The reader uses no reflection.

## Standalone record writers

Use version 13.6.0 of the processor and Stream for `@GenerateJsonWriter`,
primitive `int` and `@JsonIntegerToken`.
Use the same version for the dependencies and the annotation processor path.

```java
package example;

import de.grobmeier.jjson.annotation.GenerateJsonReader;
import de.grobmeier.jjson.annotation.GenerateJsonWriter;
import de.grobmeier.jjson.annotation.JsonIntegerToken;

@GenerateJsonReader
@GenerateJsonWriter(maxBytes = 65_536)
public record Revision(@JsonIntegerToken(max = 9_007_199_254_740_991L) long generation, int count) {}
```

```java
Revision value = new Revision(2, 4);
byte[] bytes = RevisionWriter.write(value);
String text = RevisionWriter.writeString(value); // {"generation":2,"count":4}
RevisionWriter.writeTo(value, destination);     // java.io.OutputStream
Revision copy = RevisionReader.read(bytes);
```

Omit `@GenerateJsonReader` if you only need output. Only Stream is required at runtime.
The writer calls component accessors in declaration order. It applies aliases and
[optional and nullable rules](#optional-and-nullable-components) to nested records too.
Use a dedicated output record to exclude private values. Jackson annotations have no effect.

Each call buffers one compact document. The writer counts UTF-8 bytes after escaping.
The default is 1 MiB. Set `maxBytes` from 1 through 2,147,483,646. HTTP limits are independent.
A null root, invalid component, runtime exception from an accessor or exceeded limit causes
`IllegalArgumentException` with the message `Invalid JSON document.` before any bytes reach the destination.
`writeTo` leaves the stream open and does not flush it. An I/O failure during the final write
can leave partial output and propagates as `IOException`.

### Floating-point output

In 13.6.0, standalone, Spring MVC and Jakarta REST writers accept
finite `double` and `Double` values. Use `Double` for optional or nullable fields
and `List<Double>` for arrays. The writer preserves negative zero. It rejects NaN
and both infinities before sending any bytes. Generated readers still require
`BigDecimal` for decimal numbers.

## Typed list responses in Spring MVC

Use version 13.6.0 of Stream and the processor for `@SpringMvcListWriter` and
`@JsonDynamicObject`.

```java
@SpringMvcListWriter(maxItems = 50, maxBytes = 1_048_576)
public record Feedback(int id, @JsonNullable String comment) {}
```

Register `new FeedbackListHttpMessageConverter()` before other JSON converters.
Return `List<Feedback>` from the controller. An empty list produces `[]`.
JJSON checks the declared element type even when the list is empty.
Raw lists, wildcards, unresolved type variables and other element types stay with other converters.
Use `@SpringMvcWriter` and a separate converter for single records.

The default limits are 65,536 items and 1 MiB per array. Set `maxItems` from 0 to 65,536.
The byte count includes brackets, commas and escapes. The root array counts toward the depth limit.
A null or mistyped element fails the whole response. See [HTTP responses](#http-responses) for media types and error handling.

## Dynamic object components

Use `@JsonDynamicObject` to include one JSON object under its own key.
Declare exactly `Map<String, Object>`. Apply `@JsonNullable` if the map itself can be null.

```java
public class Feed {
    @SpringMvcWriter
    public record Page(List<Item> items, @JsonNullable Integer nextBeforeId) {}

    public record Item(@JsonNullable String name,
                       @JsonDynamicObject Map<String, Object> message) {}
}
```

Register `new Feed_PageHttpMessageConverter()` for a controller that returns `Feed.Page`.
Only Spring MVC single-record writers can use a public member record as the root.
Declare it directly inside a public, non-generic top-level class.

Standalone, Spring MVC and Jakarta REST writers support dynamic components.
Keep these components out of generated readers. Only [JSON values](../jjson-stream/README.md#dynamic-json)
are allowed. All keys must be strings. The writer preserves iteration order and explicit nulls.
It rejects duplicate keys, cycles, unsupported numbers and arbitrary beans. It never searches for getters.
Select only fields that the client may see, including the contents of dynamic objects.

The enclosing writer sets one byte limit for the entire document. The depth limit of 128 includes
typed records, arrays and dynamic containers. The [Stream limits](../jjson-stream/README.md#document-limits)
also apply to each string, key, number and container. A validation failure sends no body bytes.
An I/O error can interrupt the final write.

## Spring MVC request bodies

Use `@SpringMvcReader` with `@GenerateJsonReader` to generate both `OrderReader` and
`OrderHttpMessageConverter`. The converter reads requests for this record only.

1. Configure [Maven](#maven-configuration) or [Gradle](#gradle-configuration).
   Use version 13.6.0 for Stream and the processor.
2. Include Spring Web on the application's compile and runtime classpaths.
   Spring Boot 3.5 applications with `spring-boot-starter-web` already have it.
3. Annotate the request record.

```java
package example;

import de.grobmeier.jjson.annotation.GenerateJsonReader;
import de.grobmeier.jjson.annotation.SpringMvcReader;

@GenerateJsonReader
@SpringMvcReader(maxBytes = 65_536)
public record Order(String number) {}
```

In Spring MVC 6.2, register the converter before Jackson.
Put this configuration in a package that Spring scans.

```java
package example;

import java.util.List;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.converter.HttpMessageConverter;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

@Configuration
public class OrderConfiguration implements WebMvcConfigurer {
    @Override
    public void extendMessageConverters(List<HttpMessageConverter<?>> converters) {
        converters.add(0, new OrderHttpMessageConverter());
    }
}
```

Use the record directly in your controller. With only `@SpringMvcReader`, JJSON reads the request.
The existing response converter, such as Jackson, writes the returned order.
To use the same converter in both directions, [add `@SpringMvcWriter`](#http-responses).

```java
package example;

import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class Orders {
    @PostMapping(value = "/orders", consumes = "application/json")
    public Order accept(@RequestBody Order order) {
        return order;
    }
}
```

The converter accepts `application/json` with optional parameters. Send UTF-8 bytes.
If you declare a different charset, the converter declines the request.
In this reader-only example, other converters handle vendor media types, other records and all responses.
Registration applies to every matching request for `Order`. Use a separate record to isolate one endpoint.
Remove the registration when you remove the last Spring adapter annotation.

The example limits the request to 64 KiB. The default is 1 MiB.
Spring MVC returns HTTP 400 for invalid input and HTTP 413 for an oversized body by default.
See [request limits and errors](#request-limits-and-errors) for details.
You can also add `@JakartaRestReader` to the same record. Each adapter has its own limit and requires its own framework.

## Jakarta REST request bodies

Add `@JakartaRestReader` to a root record that already has `@GenerateJsonReader`.
The compiler generates both `OrderReader` and `OrderBodyReader` in the same package.

```java
package example;

import de.grobmeier.jjson.annotation.GenerateJsonReader;
import de.grobmeier.jjson.annotation.JakartaRestReader;

@GenerateJsonReader
@JakartaRestReader(maxBytes = 65_536)
public record Order(String number) {}
```

The generated `@Provider` implements `jakarta.ws.rs.ext.MessageBodyReader<Order>`.
Use the record directly as a request parameter.

```java
package example;

import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;

@Path("/orders")
public class Orders {
    @POST
    @Consumes("application/json")
    public String accept(Order order) {
        return order.number();
    }
}
```

### Configure the application

1. Configure [Maven](#maven-configuration) or [Gradle](#gradle-configuration).
   Use version 13.6.0 for Stream and the processor.
2. Include the Jakarta REST API on the application compile classpath.
   If your application server supplies the API, use `jakarta.ws.rs:jakarta.ws.rs-api:3.1.0`
   with Maven scope `provided` or Gradle `compileOnly`. A framework such as Quarkus REST
   can supply the API and implementation together.
3. Enable provider discovery or register `OrderBodyReader.class` with your Jakarta REST application.
   Use a clean build after removing the annotation if the build tool retains generated files.

The provider accepts the exact record type and `application/json` with optional parameters.
Send UTF-8 bytes. The provider declines a request that declares a different charset.
Use [a separate provider](#http-responses) to write responses.
Registration affects every matching use of that type. Use a separate record to isolate one endpoint.
Other records can continue to use Jackson.

## HTTP responses

Use version 13.6.0 for both `jjson-processor` and `jjson-stream`. Regenerate the adapters after upgrading.
The reader annotations alone leave the existing response handling in place.

### Spring MVC

Add `@SpringMvcWriter` to the order record above. Keep the existing converter registration.
If the endpoint permits only UTF-8 JSON, declare that contract on the controller.

```java
@PostMapping(value = "/orders", consumes = "application/json", produces = "application/json;charset=UTF-8")
public Order accept(@RequestBody Order order) {
    return order;
}
```

With Jackson registered, plain `produces = "application/json"` can let Jackson write a response for a different charset.
The explicit charset can cause HTTP 406 for clients that require UTF-16LE or vendor JSON.
Check client compatibility before changing an existing mapping.

```java
package example;

import de.grobmeier.jjson.annotation.GenerateJsonReader;
import de.grobmeier.jjson.annotation.SpringMvcReader;
import de.grobmeier.jjson.annotation.SpringMvcWriter;

@GenerateJsonReader
@SpringMvcReader(maxBytes = 65_536)
@SpringMvcWriter(maxBytes = 1_048_576)
public record Order(String number) {}
```

For `{"number":"A-17","history":[]}`, JJSON reads the number and skips the history.
The controller returns the record. The same `OrderHttpMessageConverter` writes `{"number":"A-17"}`.

A separate response type needs only the writer annotation.

```java
package example;

import de.grobmeier.jjson.annotation.JsonName;
import de.grobmeier.jjson.annotation.SpringMvcWriter;

@SpringMvcWriter
public record Receipt(@JsonName("receipt-id") String id) {}
```

Register `new ReceiptHttpMessageConverter()` before Jackson, just like the order converter.
Return `new Receipt(order.number())` from a controller method with return type `Receipt`.
JJSON writes `{"receipt-id":"A-17"}`. The converter declines requests for `Receipt`.

### Jakarta REST

Add `@JakartaRestWriter` from `de.grobmeier.jjson.annotation` to the Jakarta order record above.
Enable provider discovery or register both `OrderBodyReader.class` and `OrderBodyWriter.class`.
The writer implements `MessageBodyWriter<Order>` and declares `@Produces("application/json")`.
Return the record from the resource method.

```java
@POST
@Consumes("application/json")
@jakarta.ws.rs.Produces("application/json")
public Order accept(Order order) {
    return order;
}
```

For a response-only record, use `@JakartaRestWriter` alone. You can also use both framework annotations on one record.
Each framework needs its own API on the compile classpath.

### Choose the response data

**Every record component can appear in the response.** Use a dedicated response record if the request contains private data.
The writer calls component accessors in declaration order. It honors `@JsonName` on the root and on nested records.
It ignores additional getters and Jackson annotations, including `@JsonIgnore`.
The processor warns about direct Jackson annotations on selected records and their nested records.
It cannot detect external mix-ins, custom converters or every composed annotation.
A different converter can expose additional getters or use different field names for another media type.
Check every negotiated representation. Keep private data out of the response type itself.

The root must be one supported record. Components can include [nested records and lists](#nested-records-and-lists).
Wrap a list response in a record. Null list items are invalid.

| Component | Java null |
| --- | --- |
| Required | Encoding fails |
| `@JsonOptional` | Omit the field |
| `@JsonNullable` | Write JSON null |
| Both annotations | Write JSON null |

Use `@JsonOptional @JsonNullable JsonField<T>` to preserve the difference between an omitted key and explicit null.
An absent value requires `@JsonOptional`. A present null requires `@JsonNullable`.
The wrapper itself must be non-null. The writer preserves zero, false and empty lists.

### Response limits and errors

A writer handles the exact record type and UTF-8 `application/json`. Other converters can still handle other types and vendor media types.
The limits apply only when the framework selects JJSON.
Restrict the endpoint’s accepted media types. Set a transport limit for requests that other converters can handle.
Registration applies to every matching response. Rebuild after removing an annotation. Use a clean build if the compiler retains stale generated files.

Set each writer's `maxBytes` from 1 to 2,147,483,646. The default is 1 MiB.
The request limit is independent. The writer counts UTF-8 bytes after escaping.
It applies the [Stream value limits](../jjson-stream/README.md#document-limits) and buffers the complete compact response.
Allow memory for concurrent responses. For list responses, bound the query or paginate the results.
Check the maximum encoded size before migrating an endpoint that returns an unbounded list.

An invalid value, a failing accessor or an oversized response causes an HTTP 500 error with default handling.
Spring receives `HttpMessageNotWritableException`. Jakarta REST receives `InternalServerErrorException`.
The writer sends no body bytes on encoding failure. It does not retry through Jackson.
A transport failure can interrupt the final write. The framework owns the stream and handles empty responses.
If the application has a global exception handler, test the status codes through that handler.
A catch-all handler can change an oversized request (413) or an invalid response (500) to a generic 400.

## Request limits and errors

`@SpringMvcReader` and `@JakartaRestReader` each default to 1 MiB (1,048,576 bytes).
Set `maxBytes` from 1 to 2,147,483,646.
Choose a limit that fits the application's memory budget for concurrent requests.
Each adapter buffers the whole document. It checks a single Content-Length before allocating the array.
For an unknown length, transfer encoding or content encoding, it reads at most one byte beyond the limit.
Filters that transform the body must remove or update the length header.
Each adapter leaves the stream open and uses the ordinary reader's JSON limits.
The table assumes default framework error handling.

| Condition | Result |
| --- | --- |
| Body exceeds the byte limit | HTTP 413 |
| Invalid, repeated or mismatched Content-Length on the known-length path | HTTP 400 |
| The reader throws `JsonReadException` | HTTP 400 with no parser details in the response |
| Transport I/O failure | The adapter propagates `IOException` |
| The record constructor throws an exception | The adapter propagates the original exception |

## Nested records and lists

Annotate the root record. The compiler generates one reader for the entire object.
This [example](src/it/records/src/main/java/example/Bom.java) reads metadata, components and their tags.

```java
package example;

import de.grobmeier.jjson.annotation.GenerateJsonReader;
import de.grobmeier.jjson.annotation.JsonName;
import java.util.List;

@GenerateJsonReader
public record Bom(Metadata metadata, List<Component> components) {
    public record Metadata(String timestamp) {}
    public record Component(@JsonName("bom-ref") String reference, List<String> tags) {}
}
```

```java
byte[] utf8 = """
        {"metadata":{"timestamp":"2026-12-21T10:00:00Z"},
         "components":[{"bom-ref":"c1","tags":["api","test"]}]}
        """.getBytes(java.nio.charset.StandardCharsets.UTF_8);

Bom bom = BomReader.read(utf8);
System.out.println(bom.components().get(0).reference()); // c1
```

The processor reads child records from Java source or compiled class files.
The compiler stores all four JJSON annotations in class files with `CLASS` retention.
Java reflection cannot see them. Rebuild models compiled with an earlier
source-only snapshot once. Their old class files lack aliases and input rules.

The reader passes immutable lists to canonical constructors. Empty arrays give
empty lists. The reader preserves input order and repeated values.
Your constructors control the values the records store.

The reader applies the same checks to every record. For example, a missing
reference in the second component gives `REQUIRED` at `/components/1/bom-ref`.
A null first tag gives `TYPE` at `/components/1/tags/0` for that component.

## Optional and nullable components

Use `@JsonOptional` when the sender can omit a key.
Use `@JsonNullable` when the sender can supply JSON null.
The annotations apply independently to the component that declares them.

| Declaration | Missing key | Explicit JSON null |
| --- | --- | --- |
| `String name` | `REQUIRED` error | `TYPE` error |
| `@JsonOptional String name` | Java null | `TYPE` error |
| `@JsonNullable String name` | `REQUIRED` error | Java null |
| `@JsonOptional @JsonNullable String name` | Java null | Java null |

These rules apply to reference types, including records and lists.
Use `Integer`, `Long` or `Boolean` for optional or nullable integer and boolean fields.
The reader preserves zero and false. It supplies no default value.
List elements and the root object must always be non-null.

### Choose the integer type

~~~java
@GenerateJsonReader
public record Period(@JsonOptional @JsonNullable Integer month) {}
~~~

`Integer` accepts signed 32-bit JSON integer tokens. For `month`, both an absent key and an explicit null produce Java null.
A value of `2.0` or `2e0` produces `TYPE` at `/month`. A value of `2147483648` produces `INTEGER_RANGE` at `/month`.
Check application rules such as the valid months separately.

Use `Long` or `long` for signed 64-bit values. These types continue to accept `2.0` and `2e0` because their values are exact integers.
Use `BigDecimal` when you need fractional values or decimal scale.
Primitive `int` uses the same token and range checks as `Integer` and requires a non-null value.

To require an integer token for `long`, `Long` or `JsonField<Long>`, use
[`@JsonIntegerToken`](#standalone-record-writers). Its inclusive `min` and `max` default to
the signed 64-bit limits. It preserves the component's presence and null rules.
The reader reports a JSON Pointer and a byte offset with each error.

| Input for the `generation` component above | Result at `/generation` |
| --- | --- |
| `2`, `-1` or `9007199254740991` | Accepted |
| `2.0`, `1e0` or `null` | `TYPE` |
| Missing key | `REQUIRED` |
| `1e` | `SYNTAX` |
| `9007199254740992` | `MAXIMUM` |
| `9223372036854775808` | `INTEGER_RANGE` |

Set `min = 0` to reject negative values with `MINIMUM`. Standalone and HTTP writers
check the same bounds before sending output.

### Track changes with JsonField

An update can omit a field, clear its value or supply a replacement.
Declare a [`JsonField<T>`](../jjson-stream/README.md#property-presence) component to distinguish these inputs.
The wrapper tracks presence. The annotations still determine which inputs the reader accepts.

```java
package example;

import de.grobmeier.jjson.annotation.GenerateJsonReader;
import de.grobmeier.jjson.annotation.JsonName;
import de.grobmeier.jjson.annotation.JsonNullable;
import de.grobmeier.jjson.annotation.JsonOptional;
import de.grobmeier.jjson.stream.JsonField;
import java.util.List;

@GenerateJsonReader
public record ComponentUpdate(
        @JsonName("bom-ref") String reference,
        @JsonOptional String version,
        @JsonNullable String description,
        @JsonOptional @JsonNullable JsonField<List<String>> tags) {}
```

In this [example](src/it/records/src/main/java/example/UpdateExample.java), the sender must include
`description`, even when its value is null. The reader always passes a non-null wrapper for `tags`.

| Input for `tags` | `isPresent()` | `isNull()` | `value()` |
| --- | --- | --- | --- |
| Key omitted | `false` | `false` | `null` |
| `"tags": null` | `true` | `true` | `null` |
| `"tags": []` | `true` | `false` | Immutable empty list |
| `"tags": ["api"]` | `true` | `false` | Immutable list containing `"api"` |

Use `JsonField<T>` only as the outer type of a component. Supply a supported reference type for `T`.
The compiler rejects raw wrappers, wildcards, nested wrappers and wrappers as list elements.
The wrapper adds no JSON nesting level.

## Maven configuration

Add the dependencies and compiler configuration to your application POM.
Use the same version for the processor and Stream.
The [BOM](../jjson-bom/README.md) can supply the Stream version.
Specify the processor version in both places.

```xml
<properties>
    <jjson.version>13.6.0</jjson.version>
    <maven.compiler.release>17</maven.compiler.release>
</properties>
<dependencies>
    <dependency>
        <groupId>de.grobmeier.json</groupId>
        <artifactId>jjson-stream</artifactId>
        <version>${jjson.version}</version>
    </dependency>
    <dependency>
        <groupId>de.grobmeier.json</groupId>
        <artifactId>jjson-processor</artifactId>
        <version>${jjson.version}</version>
        <scope>provided</scope>
    </dependency>
</dependencies>
<build>
    <plugins>
        <plugin>
            <artifactId>maven-compiler-plugin</artifactId>
            <version>3.13.0</version>
            <configuration>
                <annotationProcessorPaths>
                    <path>
                        <groupId>de.grobmeier.json</groupId>
                        <artifactId>jjson-processor</artifactId>
                        <version>${jjson.version}</version>
                    </path>
                </annotationProcessorPaths>
            </configuration>
        </plugin>
    </plugins>
</build>
```

Run `mvn clean compile`. Maven writes `ComponentReader.java` under
`target/generated-sources/annotations/example/`. The processor and annotations
are compile-time dependencies. The only JJSON runtime dependency is
[jjson-stream](../jjson-stream/README.md).

## Gradle configuration

Use the following Groovy configuration in your application's `build.gradle`.

```groovy
plugins {
    id 'java'
}

repositories {
    mavenCentral()
}

def jjsonVersion = '13.6.0'
dependencies {
    implementation "de.grobmeier.json:jjson-stream:$jjsonVersion"
    compileOnly "de.grobmeier.json:jjson-processor:$jjsonVersion"
    annotationProcessor "de.grobmeier.json:jjson-processor:$jjsonVersion"
}
```

Run `gradle compileJava`. Gradle writes the reader under
`build/generated/sources/annotationProcessor/java/main/`.
Use `compileOnly` for the annotations and `annotationProcessor` to run the processor.
Ordinary generated readers need only Stream on the runtime classpath.

### Incremental builds

JJSON registers an [aggregating processor](https://docs.gradle.org/current/userguide/java_plugin.html#sec:incremental_annotation_processing).
Several readers can share a child. Gradle can regenerate all readers during an
incremental build while it reuses unrelated classes. Run `gradle compileJava --info`
to see which compilation mode Gradle used.

If a separate module supplies only child records, give it the `compileOnly` dependency.
Configure the processor in the module that declares the root.
The processor reports component annotations it cannot associate with a root during compilation.

**For separate model modules, use Gradle 9.8.1 or apply this workaround.**
Gradle 8.14 can skip the consumer build when only a child annotation changes in a dependency.
The old reader then uses stale JSON keys or validation rules.
Add this input to the consumer's `build.gradle` to track the full classpath.

```groovy
tasks.named('compileJava') {
    inputs.files(classpath).withPropertyName('recordMetadata').withNormalizer(ClasspathNormalizer)
}
```

This can trigger a full consumer build when any dependency changes.
The [Gradle example](src/it/gradle/verify.sh) checks a cross-module alias change
without this extra input on Gradle 9.8.1.

## Record and input rules

- Declare a public, top-level root record in a named package.
  A [Spring response](#dynamic-object-components) can also use a public member record as its root.
  Child records can be public top-level records or public member records inside public types.
  A top-level child can also request its own reader with `@GenerateJsonReader`.
  Use no type parameters on records.
- Use `String`, `boolean`, `Boolean`, `int`, `Integer`, `long`, `Long` or `java.math.BigDecimal`.
  See [integer type rules](#choose-the-integer-type). Decimal values retain their scale.
- Use `java.util.List<T>` for arrays. Each item must be a record, `String`, `Boolean`,
  `Integer`, `Long` or `BigDecimal`. A record inside a list can contain lists.
  The processor rejects raw lists, wildcards, lists of lists, other collections and Java arrays.
- Each record and list counts as one container. The processor rejects recursive types
  and paths longer than 128 containers. You can set a lower limit when reading.
- The JSON key matches the component name unless you specify `@JsonName`.
  Keys must be unique and nonempty. Input order is unrestricted.
- Each component requires a non-null value by default, including boxed types.
  A repeated declared key gives `DUPLICATE` even if the first value was an allowed null.
- The reader checks the syntax of extra fields and skips their values.
  It rejects trailing input after the root object.
- The compiler reports unsupported declarations and conflicting generated names.
  Reserve the record name with the suffix `Reader` or `Writer` for each selected class.

Use `ComponentReader.read(utf8, new JsonReadLimits(8, 1024, 100))` to limit
depth, string length and array size. Import `de.grobmeier.jjson.stream.JsonReadLimits`.
Limits also apply to skipped values. A `JsonReadException` reports the
[error location](../jjson-stream/README.md) with the input key.
For example, a missing reference gives the JSON Pointer `/bom-ref`.

Use the [schema plugin](../jjson-codegen-maven-plugin/README.md) for root arrays,
maps or nullable list items.

## Verify the example

The repository tests use locally installed modules. Run these commands at the repository root.

```bash
mvn -Dgpg.skip=true clean install
bash jjson-processor/src/it/records/verify.sh
```

The [example](src/it/records/pom.xml) compiles without a schema and runs with Stream alone.
The separate `compare` profile generates schema readers for the flat, nested and update comparisons.

To run the [standalone Gradle example](src/it/gradle/build.gradle) and its rebuild checks, use Gradle 9.8.1.

```bash
version=$(mvn -q -N help:evaluate -Dexpression=project.version -DforceStdout)
gradle -p jjson-processor/src/it/gradle -PjjsonVersion="$version" run
bash jjson-processor/src/it/gradle/verify.sh
```

The script edits a temporary copy. It checks unchanged builds, shared children,
alias and null rule changes, clean build parity and removal of obsolete readers,
Jakarta REST providers and Spring MVC converters.
