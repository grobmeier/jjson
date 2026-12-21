#!/usr/bin/env bash
set -euo pipefail

cd "$(dirname "$0")/.."
if [[ -n ${JAVA_HOME:-} ]]; then
  export PATH="$JAVA_HOME/bin:$PATH"
fi

usage() {
  cat <<'USAGE'
Usage:
  scripts/release.sh prepare <major.minor.patch>   Update versions and push the release tag
  scripts/release.sh perform                       Deploy the prepared release
  scripts/release.sh release <major.minor.patch>   Prepare and deploy
  scripts/release.sh publish-checkout              Deploy an existing target/checkout
  scripts/release.sh clean                         Remove Maven release metadata

Use a clean checkout, JDK 17 or later, Maven, GPG and the central Maven server.
USAGE
}

die() {
  echo "ERROR: $*" >&2
  exit 1
}

check_signing() {
  grep -Eq '<id>[[:space:]]*central[[:space:]]*</id>' "$HOME/.m2/settings.xml" ||
    die "Configure the central server in ~/.m2/settings.xml."
  if [[ -t 0 ]]; then
    export GPG_TTY="${GPG_TTY:-$(tty)}"
  fi
  echo "JJSON release signing check" | gpg --clearsign >/dev/null
}

action=${1:-help}
case "$action" in
  -h|--help|help) usage; exit 0 ;;
  clean|perform|publish-checkout) [[ $# -eq 1 ]] || { usage; exit 2; } ;;
  prepare|release)
    [[ $# -eq 2 ]] || { usage; exit 2; }
    version=$2
    [[ $version =~ ^(0|[1-9][0-9]*)\.(0|[1-9][0-9]*)\.(0|[1-9][0-9]*)$ ]] ||
      die "Use a version such as 13.0.0."
    next="${BASH_REMATCH[1]}.${BASH_REMATCH[2]}.$((BASH_REMATCH[3] + 1))-SNAPSHOT"
    status=$(git status --porcelain)
    [[ -z $status ]] || die "Commit or stash changes before preparing a release."
    ;;
  *) usage; exit 2 ;;
esac

if [[ $action == clean ]]; then
  exec mvn -B release:clean
fi
# Both deployment paths must include the verified SBOMs and exclude the benchmark module.
deploy_profiles='sonatype-oss-release,sbom-verifier,!benchmarks'
if [[ $action == publish-checkout ]]; then
  [[ -f target/checkout/pom.xml ]] || die "Missing release checkout at target/checkout."
  check_signing
  cd target/checkout
  exec mvn -B "-P$deploy_profiles" clean deploy
fi

check_signing
if [[ $action == prepare || $action == release ]]; then
  # Include the optional module so its parent reference advances with the reactor.
  mvn -B -Pbenchmarks,sbom-verifier release:prepare -DautoVersionSubmodules=true \
    -DreleaseVersion="$version" -DdevelopmentVersion="$next" -Dtag="parent-$version"
  if [[ $action == prepare ]]; then
    exit 0
  fi
fi
exec mvn -B release:perform "-DreleaseProfiles=$deploy_profiles"
