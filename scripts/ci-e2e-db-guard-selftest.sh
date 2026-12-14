#!/usr/bin/env bash
# HEL-2130 / HEL-2150: run the e2e DB guard self-tests (guard + probe) strictly: a skipped case is a failure.
#
# Needs, from the environment: BACKEND_PORT (the backend under test), DATABASE_URL (that backend's JDBC URL; its database
# is the probe's "backend db"), PGUSER (role for psql/createdb/dropdb; PGPASSWORD optional for trust/peer auth).
# Creates one throwaway database for the probe's "other db", drops it on exit and fails if it is still there.
# Prints only database names, counts and the wall time; never a URL, user or password.
set -euo pipefail

cd "$(dirname "${BASH_SOURCE[0]}")/.."

for v in BACKEND_PORT DATABASE_URL PGUSER; do
  if [ -z "${!v:-}" ]; then
    echo "FAIL: $v is not set" >&2
    exit 2
  fi
done
for bin in psql createdb dropdb node npm; do
  if ! command -v "$bin" >/dev/null 2>&1; then
    echo "FAIL: required binary not found: $bin" >&2
    exit 2
  fi
done

BACKEND_DB="${DATABASE_URL##*/}"
BACKEND_DB="${BACKEND_DB%%\?*}"
OTHER="e2e_probe_other_${GITHUB_RUN_ID:-local}_$$"
if [ -z "$BACKEND_DB" ] || [ "$OTHER" = "$BACKEND_DB" ]; then
  echo "FAIL: could not derive a distinct backend database name" >&2
  exit 2
fi

OUT_DIR="${RUNNER_TEMP:-${TMPDIR:-/tmp}}"
OUT=""

finish() {
  local rc=$?
  dropdb -h localhost --if-exists "$OTHER" || rc=1
  local left
  left="$(psql -h localhost -X -Atc "SELECT count(*) FROM pg_database WHERE datname = '$OTHER'" postgres)" || left="?"
  if [ "$left" != "0" ]; then
    echo "FAIL: throwaway database $OTHER was not dropped" >&2
    rc=1
  fi
  if [ -n "$OUT" ]; then rm -f "$OUT"; fi
  exit "$rc"
}

# The trap comes first so the output file and the throwaway database are removed on every exit path.
trap finish EXIT
OUT="$(mktemp "$OUT_DIR/e2e-db-guard-selftest.XXXXXX")"
createdb -h localhost "$OTHER"
echo "throwaway database: $OTHER; backend database: $BACKEND_DB; backend port: $BACKEND_PORT"

CMD="${E2E_DB_GUARD_SELFTEST_CMD:-npm run check:e2e-db-guard:selftest}"
export E2E_DB_GUARD_SELFTEST_STRICT=1
export E2E_PROBE_BACKEND_DB="$BACKEND_DB"
export E2E_PROBE_OTHER_DB="$OTHER"

SECONDS=0
set +e
bash -c "$CMD" 2>&1 | tee "$OUT"
rc=${PIPESTATUS[0]}
set -e
echo "e2e DB guard self-tests wall time: ${SECONDS}s (exit $rc)"
if [ "$rc" -ne 0 ]; then
  exit "$rc"
fi

# Outer vacuity check, independent of the self-tests' own strict mode.
SUMMARY='^[0-9]+ passed, 0 failed, 0 skipped$'
bad="$(grep -iE 'skip' "$OUT" | grep -vE "$SUMMARY" || true)"
if [ -n "$bad" ]; then
  echo "FAIL: a self-test reported a skip:" >&2
  echo "$bad" >&2
  exit 1
fi
summaries="$(grep -cE "$SUMMARY" "$OUT" || true)"
if [ "$summaries" != "2" ]; then
  echo "FAIL: expected 2 '<n> passed, 0 failed, 0 skipped' summary lines, found $summaries" >&2
  exit 1
fi
echo "OK: both self-tests ran every case (2 summaries, 0 skipped)"
