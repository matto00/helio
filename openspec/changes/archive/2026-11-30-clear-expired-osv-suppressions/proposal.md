## Why

The three backend osv-scanner suppressions (aircompressor GHSA-vx9q-rhv9-3jvg, ZooKeeper GHSA-7286-pgfv-vxvh and
GHSA-r978-9m6m-6gm6) expired on 2026-11-26, so CI's `security` job fails on every PR (HEL-1882 is parked on it).
Re-checking the advisories shows both have fixed versions the Spark 3.5.9 line can take with a version override, so
the right fix is to upgrade, not to extend.

## What Changes

- Pin `io.airlift:aircompressor` to 2.0.3 (the advisory's only fixed version) via `dependencyOverrides`. Its public and
  protected API is identical to 0.27 (javap, all 124 classes) and it is Java 8 bytecode, so ORC 1.9.8 / Parquet keep
  linking; HEL-452's "API-breaking, needs a Spark major bump" reason does not hold.
- Pin `org.apache.zookeeper:zookeeper` (and `zookeeper-jute`) to the lowest 3.8.x version OSV reports clean (3.8.6),
  clearing both ZooKeeper advisories.
- Remove all three suppressions from `backend/osv-scanner.toml`; rewrite its header to record the new empirical scan.
- Add small backend tests proving the upgraded jars are on the classpath and still link with their Spark-line consumers.
- Fallback (only if an upgrade measurably breaks): keep that suppression with a fresh reason, `ignoreUntil = 2027-02-24`.

## Capabilities

### New Capabilities

### Modified Capabilities
- `backend-dependency-security`: adds requirements that aircompressor and ZooKeeper resolve to advisory-free versions
  with no suppression in the osv-scanner gate.

## Non-goals

- Any Spark version change, or any change to the CI `security` job / workflow files.
- Other dependency bumps, or a CVSS-threshold change.
- Files owned by sibling lanes HEL-1013 / HEL-1542 (REST connector, pipeline draft notices, e2e config).

## Impact

`backend/build.sbt` (two override entries), `backend/osv-scanner.toml`, new test file(s) under
`backend/src/test/scala/com/helio/spark/`. Runtime classpath of the backend changes (two library versions), so the
full backend suite runs. No API, schema, migration or frontend change.
