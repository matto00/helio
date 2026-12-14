#!/usr/bin/env bash
# Installs sbt into the backend image's builder stage from the official release tarball, verified against a
# pinned SHA-256 (HEL-2138). Replaces the apt-installed runner, whose first start downloaded the sbt launcher jar
# with an unbounded, silent `curl --fail --silent` and then reported any failed fetch as the false
# "(shasum mismatch)" after the thin client's 300 s wait. The tarball carries the launcher jar (bin/sbt-launch.jar),
# so the runner never downloads one.
#
# THE PIN LIVES HERE AND ONLY HERE. The Dockerfile passes no version or checksum. When `sbt.version` in
# backend/project/build.properties changes, bump SBT_VERSION and SBT_SHA256 together: scripts/docker-install-sbt.selftest.sh
# fails until the version matches. Derive the checksum yourself (download the tarball, `sha256sum` it, and
# cross-check the release's published `sbt-<version>.tgz.sha256`); never copy it from the same fetch it guards.
#
# Every fetch is bounded (connect and total timeouts), retried a bounded number of times with backoff, verified, and a
# failure names the URL and the cause: either `download failed (...)` with curl's own error, or
# `checksum mismatch: expected <x> got <y> (<n> bytes)`.
#
# The self-test overrides the pinned checksum (SBT_INSTALL_SHA256) to use local fixtures, so it cannot prove the pin
# itself is the real tarball's hash: only a real image build (or a run against the real URL) proves that.
#
# Test-only overrides (the self-test sets these; the image build sets none of them): SBT_INSTALL_URL,
# SBT_INSTALL_SHA256, SBT_INSTALL_DIR, SBT_BIN_DIR, SBT_INSTALL_CONNECT_TIMEOUT, SBT_INSTALL_MAX_TIME,
# SBT_INSTALL_ATTEMPTS, SBT_INSTALL_BACKOFF_BASE.
set -euo pipefail

SBT_VERSION=2.0.9
SBT_SHA256=351087fb5ad0d8b271f21b4c6f8e4912c8f6dbf81e1d06fe215bb165f14668b3

url="${SBT_INSTALL_URL:-https://github.com/sbt/sbt/releases/download/v${SBT_VERSION}/sbt-${SBT_VERSION}.tgz}"
expected="${SBT_INSTALL_SHA256:-$SBT_SHA256}"
install_dir="${SBT_INSTALL_DIR:-/opt}"
bin_dir="${SBT_BIN_DIR:-/usr/local/bin}"
connect_timeout="${SBT_INSTALL_CONNECT_TIMEOUT:-15}"
max_time="${SBT_INSTALL_MAX_TIME:-60}"
attempts="${SBT_INSTALL_ATTEMPTS:-3}"
backoff_base="${SBT_INSTALL_BACKOFF_BASE:-2}"

work="$(mktemp -d)"
trap 'rm -rf "$work"' EXIT
archive="$work/sbt.tgz"

reason="no attempt made"
ok=0
for ((attempt = 1; attempt <= attempts; attempt++)); do
  if ((attempt > 1)); then
    sleep $((backoff_base * (1 << (attempt - 2))))
  fi
  rm -f "$archive"
  if ! curl_err="$(curl --fail --silent --show-error --location \
    --connect-timeout "$connect_timeout" --max-time "$max_time" \
    --output "$archive" "$url" 2>&1)"; then
    reason="download failed (${curl_err:-curl exited non-zero with no message})"
    echo "sbt install attempt $attempt/$attempts: $reason" >&2
    continue
  fi
  actual="$(sha256sum "$archive" | cut -d' ' -f1)"
  bytes="$(wc -c <"$archive" | tr -d ' ')"
  if [ "$actual" != "$expected" ]; then
    reason="checksum mismatch: expected $expected got $actual ($bytes bytes)"
    echo "sbt install attempt $attempt/$attempts: $reason" >&2
    continue
  fi
  ok=1
  break
done

if [ "$ok" != 1 ]; then
  echo "ERROR: could not install sbt $SBT_VERSION from $url after $attempts attempts: $reason" >&2
  exit 1
fi

mkdir -p "$install_dir" "$bin_dir"
tar -xzf "$archive" -C "$install_dir"
if [ ! -f "$install_dir/sbt/bin/sbt-launch.jar" ]; then
  echo "ERROR: $url verified but holds no sbt/bin/sbt-launch.jar; the runner would download one at first start" >&2
  exit 1
fi
ln -sf "$install_dir/sbt/bin/sbt" "$bin_dir/sbt"
echo "sbt $SBT_VERSION installed to $install_dir/sbt (sha256 $actual)"
