# HEL-1961: Bound dense-JSON heap on default-limit REST reads (8 MiB, no value scan)

## Description

HEL-1012 added a value-count budget and a one-permit concurrency bound, but only for REST reads that opt into a body
limit above the default. A REST read at the default 8 MiB body limit is not scanned and not bounded.

**Measured:** dense JSON at the default limit peaks at 217-327 MB per read. That is over the 192 MB per-read budget
(25% of the 768 MB prod heap). Concurrent reads have no bound, so a few at once can exhaust the heap. This exposure
existed before HEL-1012.

The owner asked (2026-12-02, during HEL-1012) for this to be filed once the lane confirmed it.

origin_kind: followup
origin_ticket: HEL-1012

## Acceptance criteria

- A default-limit REST read of a dense JSON body stays within the per-read heap budget, or is refused before parsing
  with a curated message, as opt-in reads are.
- Concurrent default-limit reads cannot together exceed a stated heap bound on one instance.
- Measured before and after on the same shapes as
  `openspec/changes/archive/2026-12-02-per-source-row-cap/measurements.md`.
- Existing sources that work today still work (no false refusals on realistic payloads; state the shapes tested).

## Agent notes

Readiness project per the follow-up placement ladder (prod heap safety). HEL-1012 put every limit in
`SourceReadLimits`, with the streaming JSON value scan and the permit pool. The likely fix applies the same scan, with a
budget sized for 8 MiB, to default reads, and decides whether they share the permit pool. Evidence:
`.concertino/runs/HEL-1012/evidence/`.

## Baseline re-measured (orchestrator, Planning, 2026-12-03)

`LargeReadHeapSpec` on main 4e53a8b37, `nice -n 19 sbt -J-Xmx3g "testOnly com.helio.domain.connectors.LargeReadHeapSpec"`
(forked test JVM at the repo's local default `-Xmx3g`), single repeat. Reproduces HEL-1012 within 0.3 MB on every
shape: S5a@8MiB tiny objects 217.0 MB, S5b@8MiB one-digit numbers 326.7 MB (no scan), S1 82.5, S2 78.8, S3 paged
8 MiB pages 105.8, S7 122.0, S5e-budget 118.6, S4 43.6. Full report:
`.concertino/scratch/HEL-1961/baseline-heap-main.txt` (main checkout).

## Owner ruling (2026-12-03, recorded via `concertino answer`)

None of the three escalated options. Raise the backend container to 2 GiB (`--memory=2Gi`; heap ~1,536 MB at
`MaxRAMPercentage=75`). Default-limit REST reads get their OWN pool; opt-in reads (HEL-1012) untouched. Per-read budget
is 25% of the new heap (~384 MB), so no default read that works today is refused; state the concurrent worst case
against the new heap. Cost accepted. Takes effect on the next release only; no deploy from the lane.

## Scope addition (owner, 2026-12-03)

- Fix the `RowCapReadPathsSpec` permit-order race ("extract its head of rows inside the permit: ACQUIRED, the request,
  EXTRACT, then RELEASED", failed on main CI run 47268595666): test-only, HEL-1971's method (log RELEASED inside a
  `transform` on the read future), probe-confirmed red under a forced delay first, title byte-identical; report any other
  spec with the same unawaited `onComplete` log pattern; described in its own PR section.

## Owner ruling 2 (2026-12-03, recorded via `concertino answer`, chat)

"body-pool-per-principal-4 (owner, 2026-12-03, chat). The owner chose this knowingly over no-body-pool, after being
told: a run with more than 4 REST roots slower than 30 s busy-fails, and paged roots squeezed 4 at a time can pass the
120 s paging deadline, both of which work today. Those costs are ACCEPTED; the design gate judges the design against
this ruling and does not reopen the trade-off. Document both new failure modes in the PR, CLAUDE.md and the spec, with a
clear busy message."
