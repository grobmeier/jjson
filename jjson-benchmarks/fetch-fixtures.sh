#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
repository=${JJSON_FIXTURES:-"$HOME/.m2/repository"}
while read -r digest path; do
    [[ -n "$digest" && "$digest" != '#'* ]] || continue
    file="target/fixtures/$path"
    if [[ ! -f "$repository/$path" && ! -f "$file" ]]; then
        mkdir -p "$(dirname "$file")"
        curl -fsS --retry 2 -o "$file.part" "https://repo.maven.apache.org/maven2/$path"
        mv "$file.part" "$file"
    fi
done < fixtures.sha256
bash run.sh --check
