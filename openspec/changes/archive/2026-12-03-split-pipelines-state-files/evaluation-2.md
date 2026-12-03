## Evaluation Report — Cycle 2 (evaluation-2.md)

Reviewed HEAD `d75d765ed2cfbb0ed02a72f25118cbc53560bbed`. The base was resolved live as
`a6aaa3a5434628d069f3dea78f8ea367d15b85fa`, and main has not moved. Scratch is in
`/home/matt/Development/helio/.concertino/scratch/HEL-1966/eval1/cycle2/`. Every claim below was re-derived from the tree;
the executor's evidence was treated as claims.

### Phase 1: Spec Review — FAIL

Verified:
- **CR2 (synthesized `beforeAll`): resolved.**
  - No part contains the added statement.
  - The `ADDED_KEY`/`isAdded` exemption is gone from `parity-d4a.cjs`. Only inert `!x.addedAllowed` filters remain, and
    nothing sets that flag.
  - The dependent describes now sit in parts that re-open `describe("PipelineDetailPage")` with its hooks verbatim. Each
    re-opened describe holds at least one real test, so its hooks actually run:
    - `cancelConfirmation`: test at :102;
    - `renameBeforeunload`: test at :102;
    - `stepPreview`: test at :112;
    - `scheduleBar`: test at :107.
  - Ordering:
    - `renameBeforeunload` = main → "rename step config" → "beforeunload". beforeunload inherits
      `analyzeResponseWithRename` from the rename `beforeEach`, as at base (base :2868 → :2982).
    - Cancel confirmation follows a main-describe test, so it inherits `emptyAnalyzeResponse` and the dialog stub, as at
      base.
    - Step preview follows Run button, and schedule bar follows the main describe, matching the base predecessors.
    - The describes in `runLifecycle`, `editSource` and `startFromShape` passed without the hook in cycle 1's probes,
      and they are verbatim here.
- **CR3 (evidence): mostly resolved.**
  - `tasks.md` 3.3a and 4.2 no longer carry the stale notes.
  - `serial-check.txt` now carries the full per-part, per-scope omission list. It matches my own `SERIAL_OUT` run
    line for line (423 lines plus the header).
  - Defect: a stale extra file remains (CR2 below).
- **Scope and line counts.**
  - Since `316c297c1`, no production source or CSS has changed. Only `*.test.ts(x)`, `features/pipelines/test/*`
    helpers and `test/networkGuard.ts` changed, so cycle 1's built-CSS identity, visual check and source-module
    evidence still hold.
  - Every tracked in-scope file is at or under 400 lines, except the excluded JSON fixture (1107).

Issues:
1. **CR1 is NOT done, and the evidence says it is.**
   - `hooks/usePipelineDetailPage.analyze.test.tsx:8-9` and `hooks/usePipelineDetailPage.analyze.runCompletion.test.tsx:8-9`
     still read "F-105 open-with-persisted-steps and the stuck-guard watchdog live in `ui/PipelineDetailPage.test.tsx`".
     `analyze.test.tsx:8-9` is byte-identical to base.
   - `runCompletion.test.tsx:1-7` still describes T2/T3/T4.
   - Three records claim otherwise:
     - `evidence/allowed-diffs.txt:30` says "header comment at :8-9 repointed (line-neutral) … runCompletion header
       rewritten to describe T4 only";
     - `evidence/name-pins.txt:102` says "repointed to ui/PipelineDetailPage.analyzeSuppression.test.tsx (line-neutral)";
     - `tasks.md` says the same.
   - The regeneration of all 11 splits most likely overwrote the edit. Either way, the committed evidence records a
     change that is not in the tree.
2. **A stale evidence file.** `evidence/serial-check-omissions.txt` (467 lines) is a leftover from an earlier split. It
   lists omissions for parts that no longer exist, for example `createPlacement.trunkLast`, `draftCreate.laneDraft` and
   `spine.phonePath` (17 such lines), and it differs from the current `SERIAL_OUT`. `serial-check.txt` is the correct
   list.

### Phase 2: Code Review — FAIL (on Phase 1 issue 1; all mechanical gates are green)

Gates, re-run fresh at HEAD with `nice -n 19` and jest at 3 workers:
- `npm run lint`: 0.
- `npm run format:check`: 0.
- `npm --prefix frontend run typecheck`: 0.
- `check:openspec`, `check:repo-integrity`, `check:tokens`: 0.
- Full frontend jest: 1040 suites and 11279 tests passed.
- Build was not re-run: no source or CSS changed since cycle 1, whose build I ran (byte-identical CSS).

Titles:
- The whole-suite title multiset, compared against my cycle-1 base run (11264), is equal except for exactly the 15
  pre-declared tokenAuditSweep titles, all passed.
- Per-original compare via `split-map.txt`: all 11 originals EQUAL (for example PipelineDetailPage.test.tsx 130/130,
  draftCreate 12/12, createPlacement 11/11, spine 43/43). No head test file falls outside the map.

Parity (re-run against the current checker and parts):
- `parity-d4a.cjs`: GREEN on all 11. PipelineDetailPage has 16 parts and 2 helpers, draftCreate 4 parts, createPlacement
  6, spine 3.
- Strict `parity.cjs`: the 10 non-PipelineDetailPage originals are OK. PipelineDetailPage fails only on D4a-expected
  kinds: the delegating `jest.mock` statements, the factory function, and helper declarations reached by hooks.
- Red arms, re-run by me in a detached head worktree (since removed). Each fired:
  - Arm 2: delete the delegating `jest.mock` from `cancelConfirmation`. RED (1), "missing jest leaf".
  - Arm 5: delete the file-level `restorePhoneShell` `beforeEach`/`afterEach` from `renameBeforeunload`. RED (2),
    "missing hook leaf" x2. My first attempt failed to apply the mutation, and that green run was discarded.
  - Arm 6(iii): delete `addPipelineRoot` from the factory. RED in all 16 parts, via the returned-expression check
    ("c: returned expression equals the base factory's returned expression …"), not the shape check.
  - Extra arm: re-insert the cycle-1 synthesized `beforeAll` into `stepPreview`. RED (2), "extra head leaf" plus "setup
    leaf out of order or absent in base". The exemption is really gone.
  - After restoring: GREEN.

Other checks:
- **D4a.** `PipelineDetailPageMockFactories.ts` has 0 imports. `jest --listTests` lists 0 paths under
  `features/pipelines/test/`. Base declaration spacing is restored in the parts.
- **NETWORK_ALLOWLIST.**
  - 23 entries; every key resolves to an existing file. The 15 new PipelineDetailPage parts plus the original are
    listed, and the 3 remaining draftCreate parts plus the original. The deleted or renamed parts' entries were removed.
  - The green full jest run proves every entry is live, and that no unlisted part makes a request
    (`networkGuard.ts:155-157`).
  - Comment defect (CR3 below): the "HEL-1966 split `PipelineDetailPage.test.tsx` …" comment moved below the parts it
    describes. It now sits directly above the pre-existing base entries `creatingStep` and `draftCreate`, so it labels
    those as split parts.
- The cycle-1 judgement of the two recorded source deviations still holds, since no source changed.

### Phase 3: UI Review — PASS (carried from cycle 1, re-validated by diff)

`git diff --name-status 316c297c1..HEAD` shows no production `.ts/.tsx/.css` change. The only changes are tests, test
helpers and the network guard list. Cycle 1's running-app check (1440/1100/768/390, light and dark, all CSS parts
loaded) and the byte-identical built CSS therefore still apply. The executor's cycle-1 e2e run, with its skips judged
static, applies for the same reason.

### Overall: FAIL

### Change Requests

1. **Apply CR1 in the tree (it is claimed but absent).**
   - In `frontend/src/features/pipelines/hooks/usePipelineDetailPage.analyze.test.tsx:8-9` and
     `…/usePipelineDetailPage.analyze.runCompletion.test.tsx:8-9`, reword the citation as F-105 in
     `ui/PipelineDetailPage.test.tsx` and the stuck-guard watchdog in `ui/PipelineDetailPage.analyzeSuppression.test.tsx`.
     Keep it line-neutral.
   - Make `runCompletion.test.tsx:1-7` describe T4 only, as `allowed-diffs.txt:30` already claims.
   - Re-run whatever regenerated the parts only if you also re-apply these edits afterwards.
   - Confirm with `git diff a6aaa3a54 -- <file>` that the lines changed.
2. **Delete `evidence/serial-check-omissions.txt`** (stale, names parts that no longer exist), or regenerate it to equal
   the list in `serial-check.txt`.
3. **Fix the `NETWORK_ALLOWLIST` comment placement** in `frontend/src/test/networkGuard.ts`. Move the "HEL-1966 split
   `PipelineDetailPage.test.tsx` …" line back directly above the first PipelineDetailPage part entry
   (`…aiDraftCreate.test.tsx`), as in cycle 1, so it no longer heads the pre-existing `creatingStep`/`draftCreate`
   entries. This is a comment-only edit.

### Non-blocking Suggestions

- `evidence/decl-parity-reds.txt` still records the cycle-1 runs. Consider replacing it with a fresh run against the
  current checker. My re-runs of arms 2, 5 and 6(iii) fire as required.
- `analyze.test.tsx:15` still drops the blank line after `import type { ReactNode }` relative to base. This is cosmetic.
