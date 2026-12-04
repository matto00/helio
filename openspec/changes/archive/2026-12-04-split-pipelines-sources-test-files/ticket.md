# HEL-1977: Wave 4f: split backend test files over 400 lines in api routes (pipelines, sources)

## Description

Sub-wave 4f of the wave-4 backend test-file split (Linear parent HEL-1948), and the last one: its PR also closes
HEL-1948 if, at the final head, no tracked Scala file under `backend/src/test` is over ~400 lines. Owner ruling
2026-12-03: six sub-waves by package, one PR each.

Split every tracked Scala file over the ~400-line limit under `backend/src/test` in the pipelines and sources route
packages (8 files, 10,755 lines at a6aaa3a54, re-measured identical at the base 1dcda84e7), with no behaviour change.
HEL-1948's acceptance criteria apply.

Files (lines at the base 1dcda84e7, `backend/src/test/scala/com/helio/api/routes/`):

| File | lines |
|---|---|
| pipelines/PipelineRootRoutesSpec.scala | 424 |
| pipelines/PipelineAclSpec.scala | 442 |
| pipelines/PipelineAnalyzeProposalRoutesSpec.scala | 705 |
| pipelines/PipelineAnalyzeRoutesSpec.scala | 731 |
| pipelines/PipelineRunRoutesSpec.scala | 1,261 |
| pipelines/OutputRoutesSpec.scala | 2,159 |
| pipelines/PipelineStepRoutesSpec.scala | 2,163 |
| sources/DataSourceRoutesSpec.scala | 2,870 |

These eight are the only tracked Scala files under `backend/src/test` over 400 lines at the base.

## Acceptance criteria (from HEL-1948, scoped to this sub-wave)

- Re-measure at start; record the before and after line counts in the PR.
- Split specs by behaviour group. Every test name is kept, and the total test count does not drop: compare the
  before and after counts from `sbt testFull` (run in shards).
- `backend/project/test-suite-weights.tsv` is updated for the new suite names, so CI's backend shards stay balanced
  with real headroom. Record the shard timings from the PR's CI.
- Shared fixtures move into helpers rather than being copied. The Scala quality check and the scalatest-name guard
  stay green.
- Every resulting file at or under ~400 lines. Structure only, behaviour-preserving.
- The PR closes HEL-1977, and closes HEL-1948 only when, at the final head, no tracked Scala file under
  `backend/src/test` is over ~400 lines (measured and committed as evidence); otherwise it says "Part of HEL-1948"
  and lists what remains.

## Agent notes

- The parent cleanup epic's id (the id in HEL-1948's title prefix) is never written in a PR title, PR body, branch
  name, commit message or Linear comment.
- Precedents: 4d (HEL-1975, PR #1361) and 4e (HEL-1976, PR #1365,
  `openspec/changes/archive/2026-12-04-split-api-routes-test-files/`).
- HEL-1961 (parked) does not touch these files; only `test-suite-weights.tsv` can conflict.
