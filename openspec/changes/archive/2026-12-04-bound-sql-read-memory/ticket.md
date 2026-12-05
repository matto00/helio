# HEL-1963: Bound SQL source read memory (unbounded value size x 25,000-row ceiling)

## Description

origin_kind: followup
origin_ticket: HEL-1012

A SQL source read bounds the row count but not the size of a value. One `text`, `bytea` or `json` cell can be any
size. HEL-1012 raised the row ceiling from 1,000 to 25,000 (opt-in per source), which multiplies the worst-case read
memory by 25.

HEL-1961 covers the REST side (dense JSON at the default body limit).

Owner ruling 2026-12-02: standalone, Platform Readiness.

## Acceptance criteria

- A SQL read stays within a stated per-read heap budget (HEL-1012 uses 192 MB, 25% of the prod heap). It either caps
  the per-value or total bytes read, or refuses with a curated message naming the limit; it never ends in an OOM.
- The worst case is measured before and after (a wide/large-value table at the 25,000-row ceiling), in the same format
  as HEL-1012's `measurements.md`.
- Realistic tables keep working (state the shapes tested).

## Agent notes

Limits live in `SourceReadLimits` (HEL-1012). Consider a JDBC fetch-size plus running byte count, and whether SQL reads
above the default cap should share HEL-1012's permit pool. Evidence: `.concertino/runs/HEL-1012/evidence/`,
`openspec/changes/archive/2026-12-02-per-source-row-cap/measurements.md`.

## Driver brief (2026-12-04), binding for this run

- Start now, ahead of the file-length wave 5 (owner ruling 2026-12-04/05).
- Sibling HEL-1961 (REST side, PR #1370, all gates passed, not merged) changes `SourceReadLimits.scala`,
  `RunLimits.scala`, `ReadReservations.scala`, `DefaultReadPools.scala`, `JsonValueScan.scala`, the `Rest*` connector
  files, `SourceService.scala`, CLAUDE.md ("Per-source read limits"), `docs/deployment.md`, `infra/deploy-backend.sh`,
  `cd-backend.yml`, `test-suite-weights.tsv`. Design against PR #1370's head. Do NOT edit any of those files until
  HEL-1961 has merged to main; do the SQL-driver work first. If an edit is needed and HEL-1961 has not merged, raise a
  raise-only blocker escalation and park. Never cherry-pick or merge HEL-1961's branch.
- Avoid `DataSourceService.scala`, `SourceService.scala`, `ContentSourceSupport.scala` (HEL-1985 will split them), and
  `services/pipelines/*`, `InProcessPipelineEngine`, `PipelineRunExecutor`, `PipelineRunSucceededWrites`, workspace and
  insight services (HEL-1984). If one must be touched, park and report first.
- Measure the worst case (large text/bytea/json values at the 25,000-row ceiling) before and after in HEL-1012's
  format. Heap runs: `nice -n 19`, one measurement JVM at a time, `-J-Xmx3g`. Lane-private DB only.
- Any new limit lives in `SourceReadLimits` (no call-site literals). CLAUDE.md's "Per-source read limits" text must
  match shipped behaviour in this PR (after merging main once HEL-1961 is in).
- Merge from main BEFORE the final gate. Any file this PR creates or grows past ~400 lines is split in this PR
  (`SqlConnectorDriver.scala` is 346 lines today).
