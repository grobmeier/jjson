#!/usr/bin/env bash
# Exercise the deployment profiles with a disposable signing key and a local install.
set -euo pipefail
cd "$(dirname "$0")/.."

tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
export GNUPGHOME="$tmp/gnupg"
mkdir -m 700 "$GNUPGHOME"
gpg --batch --pinentry-mode loopback --passphrase '' --quick-generate-key \
  'JJSON release test <test@example.invalid>' rsa2048 sign 1d

# Capture the Maven arguments from both paths without invoking a deployment goal.
mkdir -p "$tmp"/{scripts,bin,.m2,target/checkout}
cp scripts/release.sh "$tmp/scripts/"
touch "$tmp/target/checkout/pom.xml"
echo '<id>central</id>' > "$tmp/.m2/settings.xml"
cat > "$tmp/bin/mvn" <<'STUB'
#!/usr/bin/env bash
printf '%s\n' "$@"
STUB
chmod +x "$tmp/bin/mvn"
capture() {
  HOME="$tmp" JAVA_HOME= PATH="$tmp/bin:$PATH" bash "$tmp/scripts/release.sh" "$1"
}
profiles=$(capture perform | sed -n 's/^-DreleaseProfiles=//p')
checkout_profiles=$(capture publish-checkout | sed -n 's/^-P//p')
if [[ "$profiles" != "$checkout_profiles" || "$profiles" != 'sonatype-oss-release,sbom-verifier,!benchmarks' ]]; then
  echo "Unexpected release profiles. perform=$profiles publish-checkout=$checkout_profiles" >&2
  exit 1
fi

mvn -B -ntp "-P$profiles" -Dmaven.repo.local="$tmp/repository" \
  -Dmaven.repo.local.tail="$HOME/.m2/repository" clean install
shopt -s nullglob
for module in jjson jjson-stream jjson-processor jjson-codegen-maven-plugin; do
  for format in json xml; do
    files=("$tmp/repository/de/grobmeier/json/$module"/*/*-cyclonedx."$format")
    if [[ ${#files[@]} != 1 ]]; then
      echo "Expected one CycloneDX $format attachment for $module. Found ${#files[@]}." >&2
      exit 1
    fi
    cmp "$module/target/bom.$format" "${files[0]}"
    gpg --batch --verify "${files[0]}.asc" "${files[0]}"
  done
done
