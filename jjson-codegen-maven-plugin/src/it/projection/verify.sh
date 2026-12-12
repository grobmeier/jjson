#!/usr/bin/env bash
set -euo pipefail

example=$(cd "$(dirname "$0")" && pwd)
reactor=$(cd "$example/../../../.." && pwd)
fixture=$(mktemp -d)
trap 'rm -rf "$fixture"' EXIT
cp "$example/pom.xml" "$fixture/"
cp -R "$example/src" "$fixture/"

mvn -B -ntp -q -N -f "$reactor/pom.xml" "$@" \
    org.apache.maven.plugins:maven-help-plugin:3.5.1:evaluate \
    -Dexpression=project.version -Doutput="$fixture/jjson.version"
jjson_version=$(<"$fixture/jjson.version")

mvn -B -ntp -f "$fixture/pom.xml" "-Djjson.version=$jjson_version" "$@" verify

mvn -B -ntp -f "$fixture/pom.xml" "-Djjson.version=$jjson_version" "$@" \
    -Dmaven.test.skip=true \
    -Dcyclonedx.reader.package=example.catalog \
    -Dcyclonedx.reader.class=CatalogReader \
    package

artifact="$fixture/target/jjson-generated-readers-example-1.0.0.jar"
entry_list="$fixture/target/jar-entries.txt"
jar tf "$artifact" > "$entry_list"
grep -Fxq 'example/catalog/CatalogReader.class' "$entry_list"
grep -Fxq 'example/generated/SettingsReader.class' "$entry_list"
if grep -Eq '^example/generated/CdxReader(\$|\.class$)' "$entry_list"; then
    printf 'The JAR contains classes from the old reader.\n' >&2
    exit 1
fi
if [[ -n $(find "$fixture/target/generated-sources/jjson" -name CdxReader.java -print) ]]; then
    printf 'The build retained an obsolete generated source.\n' >&2
    exit 1
fi
printf 'Incremental reader rename passed.\n'
