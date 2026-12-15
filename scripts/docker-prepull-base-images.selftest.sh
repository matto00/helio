#!/usr/bin/env bash
# Self-test for scripts/docker-prepull-base-images.sh (HEL-2142). No network, no docker: a stub `docker` that fails a
# configurable number of pulls, and a stub `sleep` that records the backoff it was asked for.
# Usage: docker-prepull-base-images.selftest.sh [script-under-test]
set -uo pipefail

here="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
repo="$(cd "$here/.." && pwd)"
target="${1:-$here/docker-prepull-base-images.sh}"
tmp="$(mktemp -d)"
trap 'rm -rf "$tmp"' EXIT

fails=0
pass() { echo "ok   - $1"; }
fail() { echo "FAIL - $1"; fails=$((fails + 1)); }
check() { # check <description> <command...>
  local desc="$1"
  shift
  if "$@"; then pass "$desc"; else fail "$desc"; fi
}
contains() { case "$1" in *"$2"*) return 0 ;; *) return 1 ;; esac; }

mkdir -p "$tmp/stubs"
# Stub docker: `docker pull --quiet <image>`; fails the first $STUB_FAIL_PULLS pulls of EACH image with exit 1
# (STUB_MODE=hang: sleeps 300 s instead, so the per-pull bound has to cut it off).
cat >"$tmp/stubs/docker" <<'EOF'
#!/usr/bin/env bash
image="${@: -1}"
n=$(($(grep -c -x -- "$image" "$STUB_PULLS" 2>/dev/null || true) + 1))
echo "$image" >>"$STUB_PULLS"
if [ "${STUB_MODE:-}" = "hang" ]; then exec sleep 300; fi
if [ "$n" -le "${STUB_FAIL_PULLS:-0}" ]; then echo "stub: toomanyrequests" >&2; exit 1; fi
EOF
printf '#!/usr/bin/env bash\necho "$1" >>"$STUB_SLEEPS"\n' >"$tmp/stubs/sleep"
chmod +x "$tmp/stubs/docker" "$tmp/stubs/sleep"

cat >"$tmp/Dockerfile" <<'EOF'
ARG BASE_REGISTRY=docker.io/library
FROM ${BASE_REGISTRY}/img-a:1 AS builder
RUN true
FROM ${BASE_REGISTRY}/img-b:2 AS runtime
FROM builder AS again
EOF

# run_prepull <name> [VAR=value ...]: sets $rc, $out, $pulls (pulled images, in order) and $sleeps.
run_prepull() {
  local name="$1"
  shift
  : >"$tmp/pulls-$name" && : >"$tmp/sleeps-$name"
  out="$(env PREPULL_DOCKER="$tmp/stubs/docker" PREPULL_SLEEP="$tmp/stubs/sleep" STUB_PULLS="$tmp/pulls-$name" \
    STUB_SLEEPS="$tmp/sleeps-$name" "$@" timeout --kill-after=2 20 bash "$target" "$tmp/Dockerfile" 2>&1)"
  rc=$?
  pulls="$(tr '\n' ' ' <"$tmp/pulls-$name" | sed 's/ $//')"
  sleeps="$(tr '\n' ' ' <"$tmp/sleeps-$name" | sed 's/ $//')"
}

run_prepull ok BASE_REGISTRY=mirror.example/library
check "pulls succeed (exit 0)" test "$rc" -eq 0
check "pulls both stage images, registry from the environment, no pull for a FROM of an earlier stage" \
  test "$pulls" = "mirror.example/library/img-a:1 mirror.example/library/img-b:2"
check "no backoff when the first pull works" test -z "$sleeps"

run_prepull dflt
check "without BASE_REGISTRY the Dockerfile's ARG default is used" \
  test "$pulls" = "docker.io/library/img-a:1 docker.io/library/img-b:2"

run_prepull retry BASE_REGISTRY=r STUB_FAIL_PULLS=2
check "two failed pulls per image then success exits 0" test "$rc" -eq 0
check "each failed pull is reported" contains "$out" "docker pull r/img-a:1 attempt 2/3 failed (exit 1)"
check "backoff is 5 s then 10 s, per image" test "$sleeps" = "5 10 5 10"
check "each image was pulled 3 times" test "$(wc -l <"$tmp/pulls-retry" | tr -d ' ')" = 6

run_prepull fail BASE_REGISTRY=r STUB_FAIL_PULLS=99
check "persistent failure exits non-zero" test "$rc" -ne 0
check "persistent failure: bounded at 3 pulls of the first image, the second is never reached" test "$pulls" = "r/img-a:1 r/img-a:1 r/img-a:1"
check "persistent failure: names the image" contains "$out" "could not pull r/img-a:1 after 3 attempts"
check "persistent failure: backoff is 5 s then 10 s" test "$sleeps" = "5 10"

run_prepull hang BASE_REGISTRY=r STUB_MODE=hang PREPULL_ATTEMPTS=1 PREPULL_PULL_BOUND=1 PREPULL_KILL_AFTER=1
check "a pull that never answers is cut off by the per-pull bound (exit 124 reported)" contains "$out" "attempt 1/1 failed (exit 124)"

check "the real Dockerfile's base images are the two eclipse-temurin tags" bash -c '
  out="$(PREPULL_DOCKER=echo BASE_REGISTRY=mirror.gcr.io/library bash "$1" "$2" 2>&1)"
  case "$out" in *"pull --quiet mirror.gcr.io/library/eclipse-temurin:21-jdk-jammy"*"pull --quiet mirror.gcr.io/library/eclipse-temurin:21-jre-alpine"*) exit 0 ;; *) echo "$out"; exit 1 ;; esac' _ "$target" "$repo/Dockerfile"
check "the default per-pull bound is 45 s" grep -q 'PREPULL_PULL_BOUND:-45' "$target"

echo
if [ "$fails" -eq 0 ]; then
  echo "docker-prepull-base-images selftest: PASS"
else
  echo "docker-prepull-base-images selftest: FAIL ($fails failed)"
  exit 1
fi
