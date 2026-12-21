#!/usr/bin/env bash
set -euo pipefail

example=$(cd "$(dirname "$0")" && pwd)
root=$(cd "$example/../../../.." && pwd)
fixture=$(mktemp -d)
trap 'rm -rf "$fixture"' EXIT
cp -R "$example/pom.xml" "$example/component.json" "$example/src" "$fixture/"
mvn -B -ntp -q -N -f "$root/pom.xml" "$@" \
    org.apache.maven.plugins:maven-help-plugin:3.5.1:evaluate \
    -Dexpression=project.version -Doutput="$fixture/version"
version=$(<"$fixture/version")
stream="$root/jjson-stream/target/jjson-stream-$version.jar"

# The application must compile without the schema plugin and run without the processor.
mvn -B -ntp -f "$fixture/pom.xml" "-Djjson.version=$version" "$@" compile
java -cp "$fixture/target/classes:$stream" example.Example

cp "$fixture/src/compare/java/example/Compare.java" "$fixture/src/test/java/example/"
mvn -B -ntp -f "$fixture/pom.xml" "-Djjson.version=$version" "$@" -Pcompare clean test-compile
java -cp "$fixture/target/classes:$fixture/target/test-classes:$stream" example.Compare

# A repeated javac invocation can see the previous generated class on its class path.
processor="$root/jjson-processor/target/jjson-processor-$version.jar"
mkdir -p "$fixture/classes" "$fixture/generated"
for pass in 1 2; do
    javac --release 17 -cp "$fixture/classes:$stream:$processor" -processorpath "$processor" \
        -s "$fixture/generated" -d "$fixture/classes" "$fixture/src/main/java/example/Component.java"
done
