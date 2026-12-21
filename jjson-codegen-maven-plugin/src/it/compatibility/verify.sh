#!/usr/bin/env bash
set -euo pipefail

example=$(cd "$(dirname "$0")" && pwd)
root=$(cd "$example/../../../.." && pwd)
fixture=$(mktemp -d)
trap 'rm -rf "$fixture"' EXIT

cp -R "$example/pom.xml" "$example/scores.json" "$example/src" "$fixture/"
mvn -B -ntp -f "$fixture/pom.xml" "$@" compile

# Use only the freshly packaged libraries. Do not regenerate or recompile the reader.
mvn -B -ntp -q -N -f "$root/pom.xml" "$@" \
    org.apache.maven.plugins:maven-help-plugin:3.5.1:evaluate \
    -Dexpression=project.version -Doutput="$fixture/version"
version=$(<"$fixture/version")
java -cp "$fixture/target/classes:$root/jjson/target/jjson-$version.jar:$root/jjson-stream/target/jjson-stream-$version.jar" \
    example.PreviousConsumer
echo "Core 0.3.0 and Stream 12 consumer passed with JJSON $version."
