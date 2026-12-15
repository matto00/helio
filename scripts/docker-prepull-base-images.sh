#!/usr/bin/env bash
# Pre-pulls the Dockerfile's base images with a time bound and bounded retries (HEL-2142), so the CI docker-image job's
# base-image fetches (registry mirror.gcr.io there) are bounded the way every other download in the image build is.
# The images are read from the Dockerfile's `FROM` lines, with ${BASE_REGISTRY} taken from the environment (CI sets it
# to mirror.gcr.io/library) or, if unset, from the Dockerfile's own `ARG BASE_REGISTRY=` default. A later `docker build`
# then finds them locally; BuildKit's use of a local image could not be probed on the machine this was written on
# (no buildx), so the build step carries its own step-level timeout in ci.yml as well.
#
#   docker-prepull-base-images.sh [Dockerfile]
#
# Per image: up to 3 pulls, each under `timeout --kill-after`, waiting backoff_base * 2^(k-1) seconds between pulls.
# A failed pull prints `docker pull <image> attempt k/N failed (exit c)`; after the last the script exits 1.
#
# Test-only overrides (scripts/docker-prepull-base-images.selftest.sh sets them; CI sets none):
# PREPULL_DOCKER, PREPULL_ATTEMPTS, PREPULL_BACKOFF_BASE, PREPULL_PULL_BOUND, PREPULL_KILL_AFTER, PREPULL_SLEEP.
set -uo pipefail

dockerfile="${1:-Dockerfile}"
docker_cmd="${PREPULL_DOCKER:-docker}"
attempts="${PREPULL_ATTEMPTS:-3}"
backoff_base="${PREPULL_BACKOFF_BASE:-5}"
pull_bound="${PREPULL_PULL_BOUND:-45}"
kill_after="${PREPULL_KILL_AFTER:-5}"
sleep_cmd="${PREPULL_SLEEP:-sleep}"

registry="${BASE_REGISTRY:-}"
if [ -z "$registry" ]; then
  registry="$(sed -n 's/^ARG BASE_REGISTRY=//p' "$dockerfile" | head -1)"
fi

images=()
stages=" "
while read -r kw first second third rest; do
  [ "$kw" = "FROM" ] || continue
  image="$first"
  as_word="$second"
  stage_name="$third"
  if [ "${image#--}" != "$image" ]; then # FROM --platform=... image AS name
    image="$second"
    as_word="$third"
    stage_name="${rest%% *}"
  fi
  case "$stages" in *" $image "*) continue ;; esac # FROM <an earlier stage>: nothing to pull
  images+=("${image//\$\{BASE_REGISTRY\}/$registry}")
  case "$as_word" in AS | as) stages="$stages$stage_name " ;; esac
done <"$dockerfile"

if [ "${#images[@]}" -eq 0 ]; then
  echo "ERROR: no FROM images found in $dockerfile" >&2
  exit 1
fi

for image in "${images[@]}"; do
  pulled=0
  for ((attempt = 1; attempt <= attempts; attempt++)); do
    if ((attempt > 1)); then
      "$sleep_cmd" $((backoff_base * (1 << (attempt - 2))))
    fi
    timeout --kill-after="$kill_after" "$pull_bound" "$docker_cmd" pull --quiet "$image"
    rc=$?
    if [ "$rc" -eq 0 ]; then
      pulled=1
      break
    fi
    echo "docker pull $image attempt $attempt/$attempts failed (exit $rc)" >&2
  done
  if [ "$pulled" -ne 1 ]; then
    echo "ERROR: could not pull $image after $attempts attempts" >&2
    exit 1
  fi
done
