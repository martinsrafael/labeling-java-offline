#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."

profiles=$(awk '/<profile>/{p=1} p&&/<id>/{gsub(/.*<id>|<\/id>.*/,""); print; p=0}' station-module/pom.xml | grep -v '^publish-to-server$')

mvn -q -pl station-module -am package -DskipTests -Drelease=v1 -Dreleases.dir="$PWD/server/releases"
for r in $profiles; do
  mvn -q -pl station-module -am package -DskipTests -P"$r" -Drelease="$r" -Dreleases.dir="$PWD/server/releases"
done
ls -l server/releases/*.zip
