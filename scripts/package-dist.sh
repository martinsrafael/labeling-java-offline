#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."

scripts/build-releases.sh
mvn -q -DskipTests package

version=$(sed -n "s:.*<version>\(.*\)</version>.*:\1:p" pom.xml | head -1)
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT

server="$work/poc-live-v2-server"
mkdir -p "$server/releases" "$server/keys"
cp "server/target/server-$version-exec.jar" "$server/server.jar"
cp server/releases/*.zip "$server/releases/"
cp server/keys/ed25519-private-key.pem server/keys/ed25519-public-key.pem "$server/keys/"

station="$work/StationKernel"
mkdir -p "$station/jre"
cp "station-kernel/target/station-kernel-$version.jar" "$station/station-kernel.jar"

mkdir -p dist
rm -f dist/server-dist.zip dist/station-dist.zip
(cd "$work" && zip -qrX "$OLDPWD/dist/server-dist.zip" poc-live-v2-server)
(cd "$work" && zip -qrX "$OLDPWD/dist/station-dist.zip" StationKernel)
unzip -l dist/server-dist.zip
unzip -l dist/station-dist.zip
