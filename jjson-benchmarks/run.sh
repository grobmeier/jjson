#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
classpath='target/classes:target/dependency/*'
if [[ ${1:-} == --check ]]; then
    java -cp "$classpath" benchmark.Readers
    java -cp "$classpath" benchmark.ComponentArrays
    java -cp "$classpath" benchmark.Validation
    java -cp "$classpath" benchmark.Numbers
    exec java -cp "$classpath" benchmark.ProductArrays
fi
exec java -Djmh.link.address=127.0.0.1 -cp "$classpath" org.openjdk.jmh.Main \
    -f 2 -wi 4 -w 700ms -i 6 -r 700ms -prof gc -foe true \
    -jvmArgs '-Xms256m -Xmx256m' -rf json -rff target/results.json "$@"
