## Skeptic Report — final gate (round 4, skeptic-final-4.md)

Reviewed HEAD `7c7e3cfa11d8c7bbd77a239c5bebeb057f4912cf`. The previous CONFIRMED head was `32bfc42c0`, in skeptic-final-3.md.

### What I verified (with evidence)

- **Spawn cwd guard:** `assert-cwd.sh` returned READY, with the branch `task/fix-cramped-spacing-groups/HEL-2034`.
- **The squash changed nothing.** `git diff --stat 32bfc42c0 d955de1c3` is empty, so the two trees are byte-identical.
- **The archive moved files only.** `git diff --stat d955de1c3 07ce0f51e` touches only `openspec/`:
  - 0-line renames into `archive/2026-12-10-fix-cramped-spacing-groups/`;
  - `skeptic-final-3.md` added;
  - `files-modified.md` dropped;
  - the synced `openspec/specs/ui-spacing-consistency/spec.md` added (+77 lines).
- **No product code changed.** `git diff --stat 32bfc42c0 HEAD -- frontend e2e` lists only e2e files: the two 4-line wrapper specs, the new `e2e/support/hel2034-add-source-suite.ts`, the deleted single spec, and `e2e/support/hel2034-spacing.ts` (+8/-4). No file under `frontend/` changed, and no backend file changed either.
- **Every assertion was kept.** I ran `diff -u` between the old spec (`git show 32bfc42c0:e2e/hel2034-add-source-spacing.spec.ts`) and the new suite.
  - Every `near`, `expect` and `expect.soft` call moved verbatim into `measureRhythm`, `measureDatasetForm` and `measureSqlTab`.
  - The only removals are the unused `fieldLeft` property, the per-type `Escape` (it is now once per theme), and the per-type re-open of the modal.
  - The type list, the themes and both viewports are unchanged.
  - The timeout dropped from 420 s to 180 s.
- **Screenshots are opt-in only.** `shot()` now returns early unless `HEL2034_SHOT` is set. That affects screenshots only, not any assertion.
- **The split shards correctly.** `node scripts/e2e-shard.mjs plan` places `hel2034-add-source-spacing.phone.spec.ts` on leg 3 and `.desktop.spec.ts` on leg 6, as two distinct files (`filesFromList` keys on the top-level `suite.file`). `playwright test --list` discovers 6 tests. Playwright reports their location as the support file, but sharding keys on the spec file, so this has no effect.
- **The suite passes when I run it.** Servers on 7466/10373 against `helio_hel2034`, 2 workers, nice 19: **6 passed (30.7 s)**. All 28 rhythm rows logged `[16,16,8]`. The action cell is centred (cellMid equals inputMid). The harness deleted its 6 throwaway users.
- **A mutation still turns it red.** I probed this independently and did not edit any file. In the running modal I switched chips in the REVERSE of the test's order (Image, PDF, Text/Markdown, SQL, Manual, CSV, REST, then Image again), so each mutated type is reached from a type the mutation does not govern. I measured with no mutation, then with an injected style:
  - No mutation: every type reads 16/16.
  - `.add-source-modal__stack{gap:0}`: Image, PDF, Text/Markdown, Manual and the second Image read 0/0. SQL, CSV and REST read 16.
  - `.add-source-modal__form{gap:0}`: SQL, CSV and REST read 0/0. The rest read 16.
  - The measured next sibling changes with each type (`sql-tab`, `connector-select-field`, `add-source-modal__field`, `add-source-modal__form`), so each reading comes from the form just selected.
  - Switching chips does not mask a per-type regression. `near()` is `expect.soft(|a-e|) <= TOLERANCE`, which fails the test at 0 against 16.
  - This agrees with the injection probe in evaluation-3.md, which I reproduced rather than trusted.
- **The archive is sound.**
  - The synced spec's `## Purpose` is filled in with a real sentence.
  - `grep TBD|TODO` finds no hits in the synced spec, the archived delta or the archived planning docs.
  - `workflow-state.md` in this archive dir is not tracked: `git check-ignore` matches it to `.git/info/exclude:21`, and `git ls-files` on the dir does not list it.
  - `openspec/changes/` contains only `archive`.
- **UI judgment:** this round did not repeat it. No product file changed since round 3, so the round-3 CONFIRM still stands for the visual work.

### Verdict: CONFIRM

### Non-blocking notes
- `evaluation-3.md` is untracked in the archive dir. Commit or persist it if the archive should carry it.
- The evaluator's throwaway user `hel2034-eval3-*@example.test` (id `5adefc9e-e941-4ba3-a6a8-ef6b5c4b214e`) still exists in the lane DB `helio_hel2034`. I used its existing browser session for the probe and created no users of my own.
- `files-modified.md` was dropped during the archive rather than moved. This has no effect on the product.
- The evaluator's suggestion still applies: `selectType` could wait for a type-specific sibling to appear. The form swap is synchronous today, and my probe confirms it.
