## Why

A REST read at the default 8 MiB body limit is neither value-scanned nor concurrency-bounded (HEL-1012 bounded only
opt-in reads above the default). Re-measured on main 4e53a8b37: one dense 8 MiB body peaks at 217.0 MB (tiny objects)
to 326.7 MB (one-digit numbers) of heap, over the 192 MB per-read budget (25% of the 768 MB prod heap), and nothing
stops several such reads running at once on one instance.

## What Changes

- Every 2xx body of a default-limit REST read is counted by the existing streaming scan (no String, no AST) before it is
  decoded, and its parse heap is estimated from the count and the body size, using coefficients fitted to measured shapes.
- A default-limit body whose estimate exceeds the per-read budget is refused before parsing with a curated message that
  names the source, as an opt-in body over the value budget is today. The budget (384 MB, 25% of the new 1,536 MB
  heap) is above every measured 8 MiB body, the densest included (326.7 MB), so no default read that works today is
  refused; the refusal is the backstop for a denser-than-measured shape or a raised default body limit.
- The bytes of a 2xx body being buffered are bounded per instance too, by a second weighted pool (256 MB) reserved
  before each default-limit request is issued (8 MiB each, shrunk to `Content-Length` once known): at most 32
  default-limit requests in flight per instance, a 33rd waits up to 30 s then busy-fails. Per owner ruling 2, each
  connector owner (or bare-URL caller) may have at most 4 of them in flight; a 5th waits, then fails with a curated
  per-account busy message. Accepted new failures: more than 4 concurrent slow (over 30 s) requests of one owner fail,
  and paged roots squeezed 4 at a time can exceed the 120 s paging budget.
- Concurrent default-limit reads draw their estimates from a per-instance heap pool, so together they cannot exceed a
  stated bound. A reservation that fits is granted immediately; one that does not waits up to 30 s, then the read
  fails with the existing busy message. Per owner ruling (2026-12-03) the pool is separate from the opt-in permit
  (opt-in reads untouched), and the per-read budget and the pool are 384 MB each: 25% of the 1,536 MB heap of a
  2 GiB container.
- The backend container goes from 1 GiB to 2 GiB (`--memory=2Gi`) in `.github/workflows/cd-backend.yml` (the path that
  deploys) and `infra/deploy-backend.sh`, guarded in CI to stay equal. Takes effect on the next release; nothing is
  deployed from this change.
- `LargeReadHeapSpec` gains realistic 8 MiB shapes and before/after readings on the HEL-1012 shapes;
  `measurements.md` records them.
- Docs: the CLAUDE.md "Per-source read limits" bullet and the `source-read-limits` spec stop saying default reads are
  never scanned or bounded.

## Capabilities

### New Capabilities

### Modified Capabilities
- `source-read-limits`: default-limit REST reads are now value-scanned with a heap estimate, refused over the per-read
  budget, and bounded together per instance; the "default-limit reads are not scanned / take no permit" scenarios change.

## Impact

- Backend: `SourceReadLimits`, `JsonValueScan`, `RestRequestIssuer`, `RestApiConnectorDriver` (395 lines today: any
  growth past ~400 is split in this PR), `LargeReadGate` or a sibling pool, their specs, `LargeReadHeapSpec`,
  `backend/project/test-suite-weights.tsv` for any new spec.
- No API shape, schema, migration or client change. Visible: a paging time-out and a page-2+ limit error now show in a
  run's `errorLog` and the dry-run 422 as a curated message naming the source instead of "Pipeline execution failed".
  A body denser than any measured 8 MiB shape fails with a curated
  message instead of being parsed; dense reads may wait (then busy-fail after 30 s) when the default-read pools are full.
- Deploy: `.github/workflows/cd-backend.yml`, `infra/deploy-backend.sh`, `scripts/check-cloud-run-cpu.mjs` and its selftest.
- Scope addition (owner, 2026-12-03): the test-only `RowCapReadPathsSpec` permit-order race fix (design D7).
