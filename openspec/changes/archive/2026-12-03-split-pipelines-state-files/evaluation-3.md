## Evaluation Report — Cycle 3 (evaluation-3.md)

Reviewed HEAD `52c5d7aa44eee2a81b32ade50e1b3cec381957d6` against the live-resolved base
`a6aaa3a5434628d069f3dea78f8ea367d15b85fa`. Scratch is in
`/home/matt/Development/helio/.concertino/scratch/HEL-1966/eval1/cycle3/`.

Changed since `d75d765ed` (`git diff --name-status`): the two analyze test files, `test/networkGuard.ts`,
`evidence/decl-parity-reds.txt`, the deletion of `evidence/serial-check-omissions.txt`, and `evaluation-2.md`. Nothing else
changed: no production source, no CSS, and no other test file. So the cycle-1 UI, built-CSS and e2e evidence, and the
cycle-2 CR2 regrouping verification, all still apply.

### Phase 1: Spec Review — PASS

- **CR1 (evaluation-2): done in the tree.**
  - `git diff a6aaa3a54 -- hooks/usePipelineDetailPage.analyze.test.tsx` changes exactly lines 8-9 (2 lines replaced by 2,
    so the edit is line-neutral). They now name F-105 in `ui/PipelineDetailPage.test.tsx` and the stuck-guard watchdog in
    `ui/PipelineDetailPage.analyzeSuppression.test.tsx`.
  - The base blank line after the imports is restored. Apart from that citation, the only other change from base is the
    moved T4 SSE test.
  - The `analyze.runCompletion.test.tsx` header now describes T4 only, says where it was split from, and carries the
    same corrected citation.
  - The evidence records (`allowed-diffs.txt:30`, `name-pins.txt:102`) now match the tree.
  - The `:219` citation ("fires analyzePipeline exactly once on open") remains valid, at `PipelineDetailPage.test.tsx:173`.
- **CR2: done.** `evidence/serial-check-omissions.txt` is deleted. `serial-check.txt` (which matched my own `SERIAL_OUT` in
  cycle 2) is the single omission list.
- **CR3: done.**
  - The "HEL-1966 split `PipelineDetailPage.test.tsx`…" comment sits directly above the first part entry
    (`aiDraftCreate`).
  - The pre-existing `creatingStep`/`draftCreate` entries are no longer under it.
  - This is a comment-only, 1+/1- edit.
- **Refreshed `decl-parity-reds.txt`.**
  - Arms 1-5 and 6(i)/(ii)/(iii) each record PARITY RED, followed by a restored GREEN.
  - Every part it names exists at HEAD.
  - The checks named are right: 6(i) fires "c: zero parameters and a single return statement", 6(ii) fires
    "b: second argument normalises…", and 6(iii) fires the returned-expression check "c: returned expression equals…".
  - These match my own cycle-2 re-runs of arms 2, 5 and 6(iii) against the same checker.
- The constraints still hold: C1-C8, and no new instance of the parent epic id.

### Phase 2: Code Review — PASS

Fresh at HEAD (`nice -n 19`, jest at 3 workers):
- `npm run lint`, `npm run format:check` and `npm --prefix frontend run typecheck`: exit 0.
- `check:openspec`, `check:repo-integrity` and `check:tokens`: exit 0.
- `parity-d4a.cjs` over all 11 originals: PARITY GREEN.
- Full frontend jest: 1040 suites and 11279 tests passed.
- Title multiset vs my cycle-1 base run (11264): equal, except exactly the 15 pre-declared tokenAuditSweep titles, all
  passed.
- Per-original compare via `split-map.txt`: all 11 EQUAL, and no unmapped head test files.
- Line counts: every tracked in-scope file is at or under 400 lines, except the excluded JSON fixture (1107).

### Phase 3: UI Review — PASS (cycle 1, still valid)

There has been no production source or CSS change since cycle 1, confirmed by diff in cycles 2 and 3. Cycle 1's
running-app check stands: 1440/1100/768/390, light and dark, all three CSS parts loaded, and byte-identical built CSS.

### Overall: PASS

### Non-blocking Suggestions

- `evidence/line-counts-after.txt` and `evidence/pr-table.txt` are one line stale for the two analyze files:
  - `analyze.test.tsx` is 364 at HEAD; the evidence says 363;
  - `analyze.runCompletion.test.tsx` is 234; the evidence says 235.

  Regenerate both before the PR body is written, so the recorded before/after counts are exact.
- Follow-up candidate, from cycle 1, not fixed: base `PipelineDetailPage.test.tsx` has latent order coupling between its
  describes. The later describes rely on the main describe's `beforeAll` (`stubDialogMethods`) and on leaked
  `mockResolvedValue` defaults.
