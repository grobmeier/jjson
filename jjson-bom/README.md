# JJSON BOM

The Maven bill of materials manages the versions of `jjson` and
`jjson-stream`. Importing it adds no libraries to the classpath.
Declare only the dependencies you use.

This example uses a local build. Run `mvn -Dgpg.skip=true clean install`
at the JJSON repository root first. For a released build, replace the
snapshot with the published version.

```xml
<properties>
  <jjson.version>13.0.1-SNAPSHOT</jjson.version>
</properties>

<dependencyManagement>
  <dependencies>
    <dependency>
      <groupId>de.grobmeier.json</groupId>
      <artifactId>jjson-bom</artifactId>
      <version>${jjson.version}</version>
      <type>pom</type>
      <scope>import</scope>
    </dependency>
  </dependencies>
</dependencyManagement>

<dependencies>
  <dependency>
    <groupId>de.grobmeier.json</groupId>
    <artifactId>jjson</artifactId>
  </dependency>
  <dependency>
    <groupId>de.grobmeier.json</groupId>
    <artifactId>jjson-stream</artifactId>
  </dependency>
</dependencies>
```

Maven manages build plugins separately. Set the
[code generator](../jjson-codegen-maven-plugin/README.md) version to
`${jjson.version}` under `build/plugins`. The [consumer example](../jjson-codegen-maven-plugin/src/it/projection/pom.xml)
uses this configuration. The BOM does not change the Java requirements.
For the [record processor](../jjson-processor/README.md), set the version explicitly
on the provided dependency and the annotation processor path.
Core targets Java 8. Stream, the processor and the plugin require Java 17 or later.
