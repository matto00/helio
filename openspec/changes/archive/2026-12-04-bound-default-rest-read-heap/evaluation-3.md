## Evaluation Report — Cycle 3 (evaluation-3.md)

Reviewed HEAD `22a74c83e5c6430c929ae9686e03e1c947a1080d` (pushed; includes origin/main through `af2a9bbea`, HEL-1977). The diff base `af2a9bbeaa4202f63c9ce7df8748910acccf4d63` was resolved live with `resolve-review-base.sh`. This is a cold, full re-evaluation at the final head. The last evaluator PASS (evaluation-2.md) was at `83556e0d2`.
Logs: `/home/matt/Development/helio/.concertino/scratch/HEL-1961/eval3-*.log`.

### Fresh gate runs (evaluator's own, at 22a74c83e)

| Gate | Result |
| --- | --- |
| `sbt testFull`, 10 shards (`HELIO_TEST_SHARD_COUNT=10`, `DATABASE_URL=…/helio_hel1961 DB_USER=$USER`, `nice -n 19 sbt -J-Xmx3g`, one JVM at a time, each shard under an explicit `timeout` of 290 s or less) | **green**: every shard exit 0, every shard `[hel1468-guard] failed=0 aborted=0 unreadable=0`. 11,811 succeeded, 0 failed, 5 canceled. Per shard (s / succeeded): 0: 128/442, 1: 146/1005, 2: 153/1065, 3: 174/1271, 4: 172/1260, 5: 160/1889, 6: 178/1179, 7: 187/1373, 8: 176/1227, 9: 262/1100. The 5 cancels are the same measurement-only cases as cycles 1-2 (`HELIO_MEASURE=1` report-only, the 500 ms metric case, the draft-preview 192 MB heap case). No known flake fired; no shard hit a deadline. The shard partition check passed, so the new `DefaultReadExtractionSpec` has its weights row. |
| Key specs in that run | `RowCapRunSpec` "…held from before the first page request until the rows exist, one permit per read (R6/M11 order)" passed (shard 0, file unchanged). `RowCapReadPathsSpec` "extract its head of rows inside the permit: ACQUIRED, the request, EXTRACT, then RELEASED" passed. `DefaultReadHeapSpec`, `DefaultReadExtractionSpec`, `JsonValueScanSpec`, `DefaultReadRunLimitsSpec`, `DefaultReadPoolsSpec`, `DefaultReadLeakSpec`, `DefaultReadDriverSpec` all ran and passed. |
| `npm run lint`, `format:check` | green |
| `check:cloud-run-cpu`, `check:cloud-run-cpu:selftest` | green (`check-cloud-run-cpu OK`, `selftest OK`) |
| `check:scala-quality`, `check:openspec`, `check:spec-structure` | green (scala-quality: clean, soft warnings only) |
| `openspec validate … --type change` | skipped: the change is archived, so it cannot be validated as an active change (per the brief). `check:openspec` and `check:spec-structure` pass on the canonical tree. |

### Phase 1: Spec Review — PASS

- **Acceptance criteria.** All four are covered. (1) Dense default reads are scanned, estimated and refused over 384 MB before decoding (`RestRequestIssuer.scala:173-176`). (2) Concurrent default reads are bounded by the 256 MB body pool, the 384 MB parse pool and 4 slots per principal, and `measurements.md` states the per-instance bound against the 1,536 MB heap. (3) Before/after measurements are on the HEL-1012 shapes. (4) Realistic shapes R1-R5 are admitted. Both owner rulings (2 GiB with its own pool; 4 per principal, with both failure modes documented) are implemented as ruled. The scope addition (the RowCapReadPathsSpec race) is done test-only, with an unchanged title.
- **Tasks.** All are checked. The cycle-3 additions (7.1 key counts, 7.2 extraction hold, 7.3 deterministic deadline case) match the code. Tasks 2.1, 6.1 and 6.2 honestly say red came from mutation runs.
- **Scope.** The cycle-3 production delta from `83556e0d2` to HEAD touches only `ReadReservations.scala`, `RestPagedFetch.scala` and a 3-line `RestApiConnectorDriver.scala` change. The other `src/main` files in that range came from the main merges, not from this ticket.
- **Planning artifacts.** These match the code. The evaluation-2 suggestion for `measurements.md` §1.4 (the preview row) is done: it now says the preview names the source via `forSource`. design.md's new Gate-Chain Implications Checklist matches the scripts: no subprocess or env; the selftest's only write is an `mkdtempSync` dir under the OS tmpdir, removed with `rmSync` (`check-cloud-run-cpu.selftest.mjs:152,159`).
- **Constraints.** C1 (red-first ordering missed, already recorded and accepted) is otherwise honoured. C2 is honoured: the opt-in path is unchanged, `withReads` is `Off` above the default limit, and RowCapRunSpec is unchanged and green.

### Phase 2: Code Review — PASS

**Cycle-3 production change: `ReadReservations.extracting` and the `reads` parameter on `RestPagedFetch`**

This is correct. `finish()` closes the holder, then skips `releaseHeldParse` while `extractingNow` is set. `extracting`'s `finally` clears the flag and releases if the holder is closed.

I traced both interleavings of `finish` and the end of extraction:
- In either order, exactly one release happens.
- `releaseHeldParse` swaps `heldParse` to 0 under the lock, so a second release is a no-op.

Both production extraction sites are wrapped: the paging loop (`RestPagedFetch.scala:83`, including `acc ++ rows`) and the HEL-1901 probe (`:126`). The driver passes `reads = reads` to its `RestPagedFetch` (`RestApiConnectorDriver.scala:302`). The unpaged paths extract inside the outer future before `withReads`' `transform` calls `finish`, so they do not need the wrapper.

**`JsonValueScan.scan` keys**

These come from the same single pass. `count` delegates to `scan`, so the opt-in counts are unchanged; the existing cases are green. `JsonValueScanSpec` adds 7 key cases: flat, nested, escaped, whitespace before the colon, string values, empty object, and the 8 KiB boundary. `DefaultReadHeapSpec:117,139` now asserts that the production `scan` equals its own counter on every shape, outside the measure gate.

**Tests are meaningful**

- `DefaultReadExtractionSpec` blocks `toRows` past a 400 ms deadline. It asserts `parse.inUse == 5000` after the fetch completes, and 0 once extraction returns, for both the loop and the probe.
- The mutation evidence shows the tests go red when the guard is removed:
  - `red-finish-ignores-extraction.txt`
  - `red-probe-extraction-not-held.txt`
  - `red-keys-never-incremented.txt`
  - `red-deadline-body-released-mid-read.txt`; skeptic-final-3 reproduced this one independently.
- The `DefaultReadDriverSpec` lagging-clock fix is test-only and deterministic. It uses the existing `retryTiming` seam.

**File sizes (CONTRIBUTING 400-line rule)**

- `RestApiConnectorDriver.scala` shrank from 395 to 369 lines.
- `SourceService.scala` is 505 lines both at base and at HEAD. It is not grown, so it stays in the existing backlog.
- Every new file is 252 lines or less.
- There are no inline FQNs (`check:scala-quality` is clean).

**Docs**

- CLAUDE.md, `DraftPreviewConfig` and `RunLimits` describe the 768 MB figure as the former heap, with the change explained.
- `docs/deployment.md` states the 2 GiB container.
- `--memory=2Gi` is set in both `cd-backend.yml` `flags:` and `infra/deploy-backend.sh`, and is guarded by the checker.

### Phase 3: UI Review — N/A

No file matches `frontend/**`, `ApiRoutes.scala` or `schemas/**`. The one trigger match is `openspec/specs/source-read-limits/spec.md`, a backend read-limits spec with no UI surface, so I started no servers.

### Overall: PASS

### Non-blocking Suggestions

- **`extractingNow` is a boolean, not a counter.** It is correct today because one read's extractions are sequential: the probe runs only after page one's extraction ends. A counter (or a comment saying extractions never overlap) would keep that safe if the paging loop ever ran pages concurrently.
- **Narrow window after `finish`.** In `RestPagedFetch`, the `overdue` check (`:82`) runs before `reads.extracting(...)`. If the deadline fires between the two, `finish` has already released the page's parse reservation, and extraction runs unreserved. The window is a few instructions wide and the bound slips by at most one page. Optionally, have `extracting` skip or short-circuit when the holder is already closed.
- **Lagging clock comment.** skeptic-final-3 suggested a one-line comment in `DefaultReadDriverSpec` saying the lagging clock relies on `RestPagedFetch.fetch` being the first `nowMillis` caller. It is still absent. It is harmless, because a wrong order fails loudly.
- **Stale 768 MB text in specs.** The canonical specs `pipeline-run-memory-bounds` and `pipeline-draft-preview-api` still say "under a 768 MB heap" in their scenarios. Those scenarios are about the 192 MB budgets, which are unchanged, and this PR does not touch those specs. A later tidy could reword them as "the former 768 MB heap".
- **Carried from evaluation-2: RowCapRunSpec "(R8 default)".** It still calls default bodies "unscanned"; this was reported as a follow-up. The PR body must carry three things:
  - the per-owner cap section, quoting owner ruling 2;
  - the RowCapReadPathsSpec race-fix section;
  - the 6.5(e) note.
