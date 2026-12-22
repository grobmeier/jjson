#!/usr/bin/env bash
set -euo pipefail

example=$(cd "$(dirname "$0")" && pwd)
root=$(cd "$example/../../../.." && pwd)
fixture=$(mktemp -d)
trap 'rm -rf "$fixture"' EXIT
cp -R "$example/build.gradle" "$example/settings.gradle" "$example/src" "$fixture/"
mvn -B -ntp -q -N -f "$root/pom.xml" "$@" \
    org.apache.maven.plugins:maven-help-plugin:3.5.1:evaluate \
    -Dexpression=project.version -Doutput="$fixture/version"
version=$(<"$fixture/version")
options=(--offline --console=plain --info --no-build-cache "-PjjsonVersion=$version")
for option in "$@"; do
    if [[ $option == -Dmaven.repo.local=* ]]; then
        options+=("$option")
    fi
done
cd "$fixture"
sources=src/main/java/example
generated=build/generated/sources/annotationProcessor/java/main/example
classes=build/classes/java/main/example
log="$fixture/build.log"

build() {
    "${GRADLE:-gradle}" "${options[@]}" "$@" > "$log" 2>&1 || { cat "$log"; exit 1; }
    grep -E '^> Task :compileJava|[Ii]ncremental compilation of|[Ff]ull recompilation|^Read ' "$log"
}

incremental() {
    build run "$@"
    if ! grep -q 'Incremental compilation of' "$log"; then
        echo 'Expected Gradle to compile incrementally.' >&2
        exit 1
    fi
}

# A second root shares the same child. Keep it independent of the application.
sed 's/record Bom(/record Catalog(/' "$sources/Bom.java" > "$sources/Catalog.java"
build run
test -s "$generated/CatalogReader.java"
test -s "$generated/CatalogWriter.java"
test -s "$classes/CatalogReader.class"
build run
grep -q ':compileJava UP-TO-DATE' "$log"

echo '// Application edit' >> "$sources/Example.java"
incremental

# Change only the child's alias, then only its null and omission rules.
child="$sources/Component.java"
sed 's/bom-ref/id/' "$example/$child" > "$child"
incremental --args='components id'
sed 's/bom-ref/id/; s/@JsonOptional @JsonNullable //' "$example/$child" > "$child"
incremental --args='components id required'
cp "$generated/CatalogReader.java" "$fixture/CatalogReader.java"
cp "$generated/CatalogWriter.java" "$fixture/CatalogWriter.java"

sed 's/"components"/"items"/' "$example/src/main/java/example/Bom.java" > "$sources/Bom.java"
incremental --args='items id required'
cp "$generated/BomReader.java" "$fixture/BomReader.java"
build clean run --args='items id required'
cmp "$generated/BomReader.java" "$fixture/BomReader.java"
cmp "$generated/CatalogReader.java" "$fixture/CatalogReader.java"

cmp "$generated/CatalogWriter.java" "$fixture/CatalogWriter.java"
# Remove only the writer annotation. The reader and the other root must remain.
sed '/^@GenerateJsonWriter$/d' "$sources/Catalog.java" > "$fixture/reader-only.java"
cp "$fixture/reader-only.java" "$sources/Catalog.java"
build compileJava
test -s "$classes/CatalogReader.class"
test -s "$classes/BomWriter.class"
test ! -e "$generated/CatalogWriter.java"
test ! -e "$classes/CatalogWriter.class"
test ! -e "$classes/CatalogWriter\$ResponseBody.class"

rm "$sources/Catalog.java"
build run --args='items id required'
test ! -e "$generated/CatalogReader.java"
test ! -e "$classes/CatalogReader.class"
# Repeat the alias change across a project boundary. The child needs only the annotations.
mkdir -p "model/$sources"
mv "$child" "model/$child"
echo "include 'model'" >> settings.gradle
cat > model/build.gradle <<'EOF'
plugins { id 'java-library' }
repositories { mavenLocal() }
dependencies { compileOnly "de.grobmeier.json:jjson-processor:$jjsonVersion" }
tasks.withType(JavaCompile).configureEach { options.release = 17 }
EOF
cat >> build.gradle <<'EOF'
dependencies { implementation project(':model') }

// Gradle 8.14 can skip compilation after a record annotation changes in a dependency.
if (GradleVersion.current() < GradleVersion.version('9.8.1')) {
    tasks.named('compileJava') {
        inputs.files(classpath).withPropertyName('recordMetadata').withNormalizer(ClasspathNormalizer)
    }
}
EOF
build clean run --args='items id required'
sed 's/@JsonOptional @JsonNullable //' "$example/$child" > "model/$child"
build run --args='items bom-ref required'
# Change only the compiled child's integer bound. Both generated classes must change.
checkBound() {
    grep -Fq "readIntegerToken(-9223372036854775808L, ${1}L)" "$generated/BomReader.java"
    grep -Fq ", -9223372036854775808L, ${1}L)" "$generated/BomWriter.java"
}
checkBound 2
sed 's/@JsonOptional @JsonNullable //; s/max=2/max=3/' "$example/$child" > "model/$child"
build run --args='items bom-ref required'
checkBound 3
# Use the API cached by the processor tests. The ordinary reader above needs no Jakarta classes.
echo "dependencies { compileOnly 'jakarta.ws.rs:jakarta.ws.rs-api:3.1.0' }" >> build.gradle
model="$sources/Bom.java"
cp "$model" "$fixture/original.java.txt"
sed 's/^@GenerateJsonReader$/@GenerateJsonReader @de.grobmeier.jjson.annotation.JakartaRestReader/' \
    "$fixture/original.java.txt" > "$model"
build compileJava
test -s "$generated/BomBodyReader.java"
test -s "$classes/BomBodyReader.class"
cp "$fixture/original.java.txt" "$model"
build compileJava
test -s "$classes/BomReader.class"
test ! -e "$generated/BomBodyReader.java"
test ! -e "$classes/BomBodyReader.class"
# Compile the converter with Spring Web from the processor test classpath.
echo "dependencies { compileOnly 'org.springframework:spring-web:6.2.19' }" >> build.gradle
sed 's/^@GenerateJsonReader$/@GenerateJsonReader @de.grobmeier.jjson.annotation.SpringMvcReader/' \
    "$fixture/original.java.txt" > "$model"
build compileJava
test -s "$generated/BomHttpMessageConverter.java"
test -s "$classes/BomHttpMessageConverter.class"
test ! -e "$generated/BomBodyReader.java"
# Adding and removing a response writer must update the existing converter.
cp "$model" "$fixture/read-only.txt"
sed 's/^@GenerateJsonReader /@GenerateJsonReader @de.grobmeier.jjson.annotation.SpringMvcWriter @de.grobmeier.jjson.annotation.JakartaRestWriter /' \
    "$fixture/read-only.txt" > "$model"
build compileJava
test -s "$classes/BomBodyWriter.class"
test -s "$classes/BomHttpMessageConverter\$ResponseBody.class"
cp "$fixture/read-only.txt" "$model"
build compileJava
test -s "$classes/BomHttpMessageConverter.class"
test ! -e "$classes/BomHttpMessageConverter\$ResponseBody.class"
test ! -e "$classes/BomBodyWriter.class"
test ! -e "$generated/BomBodyWriter.java"
cp "$fixture/original.java.txt" "$model"
build compileJava
test -s "$classes/BomReader.class"
test ! -e "$generated/BomHttpMessageConverter.java"
test ! -e "$classes/BomHttpMessageConverter.class"
# Generate and remove the typed list converter independently of the single-record converter.
sed 's/^@GenerateJsonReader$/@GenerateJsonReader @de.grobmeier.jjson.annotation.SpringMvcListWriter(maxItems=50)/' \
    "$fixture/original.java.txt" > "$model"
build compileJava
test -s "$classes/BomListHttpMessageConverter.class"
test ! -e "$classes/BomHttpMessageConverter.class"
cp "$fixture/original.java.txt" "$model"
cat > "$sources/Feed.java" <<'EOF'
package example;
import de.grobmeier.jjson.annotation.*;
public class Feed {
    @SpringMvcWriter public record Page(java.util.List<Row> items) {}
    public record Row(@JsonDynamicObject java.util.Map<String, Object> message) {}
}
EOF
build compileJava
test ! -e "$classes/BomListHttpMessageConverter.class"
test ! -e "$generated/BomListHttpMessageConverter.java"
test -s "$classes/Feed_PageHttpMessageConverter.class"
grep -q 'dynamicObject(' "$generated/Feed_PageHttpMessageConverter.java"
sed 's/@JsonDynamicObject java.util.Map<String, Object>/String/' "$sources/Feed.java" > "$fixture/typed.txt"
cp "$fixture/typed.txt" "$sources/Feed.java"
build compileJava
if grep -q 'dynamicObject(' "$generated/Feed_PageHttpMessageConverter.java"; then exit 1; fi
rm "$sources/Feed.java"
build compileJava
test ! -e "$classes/Feed_PageHttpMessageConverter.class"
test ! -e "$generated/Feed_PageHttpMessageConverter.java"
echo "Gradle reader and writer checks passed."
