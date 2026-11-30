## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed HEAD `812ceab4a172b884f154e81595dffe478fddd689` against live base `014317f538d3ec10f0394407f2c36d7e8e4fb7d4`
(resolve-review-base.sh). Evaluator scratch: `/home/matt/Development/helio/.concertino/scratch/HEL-1893/evaluator/`.
Persisted scan summary: `/home/matt/Development/helio/.concertino/runs/HEL-1893/evidence/.concertino/scratch/HEL-1893/evaluator/eval-scan-summary.txt`.

### Phase 1: Spec Review — PASS

- AC "check each advisory for a compatible fixed version": both have one. Re-derived: aircompressor 0.27 and 2.0.3
  have the same 124 classes and byte-identical `javap -protected` output (0 diff lines, 52,338 bytes each); 2.0.3 is
  class-file major 52. HEL-452's "API-breaking" reason is indeed false. ZooKeeper 3.8.6 scans clean.
- AC "upgrade and remove that suppression": `backend/build.sbt` overrides aircompressor 2.0.3, zookeeper and
  zookeeper-jute 3.8.6; all three `[[IgnoredVulns]]` removed from `backend/osv-scanner.toml`.
- AC "re-verify ZooKeeper reachability from the current tree": re-ran myself. `spark.masterUrl = "local[*]"`
  (application.conf:147), `SPARK_MASTER_URL` set nowhere in infra/workflows/Dockerfile, `recoveryMode`/`spark.deploy`
  config set nowhere (the only `spark.deploy` hits are class names in the dev-only `infra/docker-compose.spark.yml`,
  which sets no recovery mode). Moot after the upgrade, but recorded.
- AC "fresh reason + 90-day ignoreUntil for remaining suppressions": vacuous, none remain.
- AC "unsuppressed scan recorded; suppression list == scan": re-run independently, empty == empty (see Phase 2).
- AC "security job passes in CI; full backend suite": local reproduction of the exact CI steps is green; executor shard
  logs show 4/4 green; I re-ran shard 2 (contains the new spec) with identical counts. CI itself is a post-push check.
- Spec delta scenarios: SBOM has exactly one `io.airlift:aircompressor:2.0.3`, one `zookeeper:3.8.6`, one
  `zookeeper-jute:3.8.6`; ORC round-trip and Curator-link scenarios covered by `TransitiveJarLinkageSpec`.
- Tasks all checked and match the diff. No scope creep (2 override blocks, toml, 1 new spec, evidence). No Spark
  version change (C15). Red scan evidence committed in cf7226d15 before any build.sbt edit (C12). Constraints C1-C15
  honoured in the diff.

### Phase 2: Code Review — PASS

Gates run fresh by the evaluator (in WORKTREE_PATH; CLEAN_WORKTREE not set):
- `sbt generateSbom` (branch): 252 components; diff vs executor's base SBOM is exactly the 3 expected version changes.
- osv-scanner v2.5.1 (downloaded fresh from the ci.yml URL into evaluator scratch):
  - Green, unsuppressed (empty config): exit 0, 0 groups.
  - Green, CI invocation (`--config=osv-scanner.toml`, from `backend/`) + ci.yml jq filter extracted verbatim from
    ci.yml lines 510-533: exit 0, 0 failing groups. The comment-only config is accepted.
  - Red, base SBOM unsuppressed: exit 1, exactly GHSA-vx9q-rhv9-3jvg (8.2), GHSA-7286-pgfv-vxvh (9.1),
    GHSA-r978-9m6m-6gm6 (5.3).
  - Red, base SBOM with main's REAL committed `osv-scanner.toml` (not a back-dated copy) under `TZ=UTC`: exit 1,
    0 filtered, jq filter reports 2 failing groups (aircompressor 8.2, zookeeper 9.1) — exactly what CI saw.
- On the red-evidence discrepancy: the cause is time zone, not scanner behaviour. This machine is PST (local date was
  still 2026-11-25 at 00:42Z/01:36Z), and osv-scanner compares `ignoreUntil` against local time. Under the local TZ the
  committed config still filtered 3 at 01:36Z; under `TZ=UTC` (CI's runner TZ) it filtered 0. So the executor's
  back-dated-copy red was a valid simulation, and the real-config red is now independently demonstrated. Adequate.
- `testOnly TransitiveJarLinkageSpec Lz4CodecSpec`: 6/6 passed (actually executed, not cached).
- `testFull` shard 2 of 4 (lane DB helio_hel1893): exit 0, succeeded 2508, failed 0, canceled 3 — identical to the
  executor's shard-2 log; spec ran in it.
- Classpath: my exported `Runtime/dependencyClasspath` equals the executor's cp-after (255 modules); vs cp-before only
  aircompressor and the two zookeeper jars change; logback 1.5.38 and netty 4.1.137.Final still win; no new module or
  downgrade. Test classpath carries the same versions.
- `npm run check:scala-quality` (clean, no warning for the new file), `check:openspec`, `check:spec-structure`,
  `format:check`, `check:repo-integrity`: all exit 0. No frontend files changed, so frontend lint/jest/build N/A.

Code review: overrides carry concise HEL-1893 rationale comments matching the existing style; the toml header is
accurate and keeps the "no suppression without reason" rule. The spec imports at top (no inline FQNs), uses ORC's own
`OrcCodecPool` codecs (so it tests ORC-to-aircompressor binary linkage, not aircompressor alone), builds the ZooKeeper
handle on the test thread (non-vacuous), and its version assertions were mutation-checked red per override. No dead
code, no over-engineering. Issues: none blocking.

### Phase 3: UI Review — N/A

No changed file matches `frontend/**`, `backend/src/main/scala/routes/ApiRoutes.scala`, `schemas/**` or
`openspec/specs/**` (the spec delta lives under `openspec/changes/`). No servers started.

### Overall: PASS

### Change Requests

none

### Non-blocking Suggestions

- `evidence/red-scan-before.txt` section (b) says osv-scanner "was still honouring [ignoreUntil] at 00:42 UTC". The
  measured cause is the local PST time zone (osv-scanner evaluates `ignoreUntil` in local time); under `TZ=UTC` the real
  committed config fails exactly as CI did. Consider correcting that sentence so the evidence does not imply a scanner
  quirk.
- `TransitiveJarLinkageSpec.scala:79` could compare against `classOf[ZooKeeper].getName` instead of a string literal.
