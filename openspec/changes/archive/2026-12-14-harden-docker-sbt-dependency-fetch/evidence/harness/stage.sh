#!/usr/bin/env bash
# Stages the committed scripts and repository lists for a green simulation (HEL-2142), transforming ONLY what the
# simulation needs: the Maven Central URL in the committed Central-first list is replaced with the fake repository.
#
#   stage.sh STAGE_DIR [--drop-mirror]
#
# STAGE_DIR gets docker-sbt-update.sh, docker-sbt-repositories.txt and docker-sbt-repositories-mirror-only.txt.
#   default       Central URL -> http://127.0.0.1:18401/maven2/ ; the mirror entries stay (the real Google mirror)
#   --drop-mirror also removes the mirror entry from BOTH lists, so only the script's retry can save the run
set -euo pipefail
stage="$1"
drop_mirror="${2:-}"
here="$(cd "$(dirname "$0")" && pwd)"
scripts="$(cd "$here/../../../../../../scripts" && pwd)"
fake_url="http://127.0.0.1:18401/maven2/"

mkdir -p "$stage"
cp "$scripts/docker-sbt-update.sh" "$stage/docker-sbt-update.sh"
chmod +x "$stage/docker-sbt-update.sh"
sed "s#https://repo1.maven.org/maven2/#$fake_url#" "$scripts/docker-sbt-repositories.txt" >"$stage/docker-sbt-repositories.txt"
cp "$scripts/docker-sbt-repositories-mirror-only.txt" "$stage/docker-sbt-repositories-mirror-only.txt"
if [ "$drop_mirror" = "--drop-mirror" ]; then
  sed -i '/google-mirror/d' "$stage/docker-sbt-repositories.txt" "$stage/docker-sbt-repositories-mirror-only.txt"
  # the mirror-only list would be empty: the retry attempt uses the same (rate-limited) fake, so only the retry itself helps
  printf '  fake-only: %s\n' "$fake_url" >>"$stage/docker-sbt-repositories-mirror-only.txt"
fi
echo "staged $stage:"
grep -v '^#' "$stage/docker-sbt-repositories.txt"
echo "--- mirror-only:"
grep -v '^#' "$stage/docker-sbt-repositories-mirror-only.txt"
