## Skeptic Report — design gate (round 5, skeptic-design-5.md)

Deliverable: HEL-1965 (sub-wave 3a, `frontend/src/features/panels/`). Reviewed at HEAD
64a64faed9bda0b88a4309e060c816e04a363a05. That is the base: there are no commits yet and the change dir is untracked.
I formed my own view from the artifacts and the worktree before I checked the prior rounds' findings.

### What I verified (with evidence)

- **Spawn guard.** `assert-cwd.sh` printed `READY ambient=/home/matt/Development/helio
  branch=task/split-panels-files-over-400/HEL-1965`.
- **Round-4 CR1 (bare hook-registering calls) is resolved in substance, not just re-worded.**
  - D4 (R) now names every top-level or describe-scoped bare call statement other than `describe`/`it`/`test`. Its
    example is `ownDashboardsInThisFile(...)`, cited at `seedOwnedDashboard.ts:49-56`. Such a call is repeated in
    every part that opens its scope and is never omitted.
  - D6(b) adds these calls to both the deduplicated setup-leaf category and the per-part, per-scope setup set.
  - Red arm (5) deletes the call from one part.
  - C9 in tasks.md mirrors the rule.
  - Ground truth: `grep -c "ownDashboardsInThisFile("` finds 1 hit in each of 4 of the 18 in-scope test files
    (`PanelDetailModal.test.tsx`, `PanelCard.crossFilterServer.test.tsx`, `PanelCard.crossFilter.test.tsx`,
    `PanelCardHeader.refreshFullscreen.test.tsx`). That matches the design's "4 of the 18".
- **Round-4 CR2 (red-arm count) is resolved.** D6(b) says "red five times" and lists arms (1) to (5). tasks.md 4.2
  lists the same five.
- **Round-3 CR1 (repeat vs move) still holds after the revision.** The single precedence rule (R)/(M) is unchanged
  apart from the bare-call addition. That addition sits inside (R) and touches neither (M) nor the import-counts-as-
  present clause.
- **No new contradiction between D4, D6(b) and tasks.md.**
  - D4's rule "omitting an unreached `let`/`const`/helper is allowed" agrees with (R)'s "in each part that needs
    it". It also agrees with D6(b)'s listed-omission rule.
  - Hooks and bare calls are "never omitted" in both D4 and D6(b).
- **Pins re-checked against the worktree.**
  - `crossFilterTrigger.sourceScan.test.ts:34-38` expects exactly `panelsSlice.ts` and `PanelInspectView.tsx`.
  - `scripts/check-tokens.mjs:93` maps `--dashboard-grid-background-override` to `PanelList.tsx`.
  - Every `PanelContent.css`/`PanelGrid.css` text read that D5 lists is present: `PanelContent.metricSecondaryText.css.test.ts:10`,
    `PanelContent.truncationNoteStyle.test.ts:10`, `panelCardStyle.tones.test.ts:25`, `PanelGrid.css.test.ts:8`,
    `motionTokenGuard.css.test.ts:168-171` and `focusRingTokenGuard.css.test.ts:777`.
  - My grep of `scripts frontend/src e2e .github package.json` found no other text read of either stylesheet. The
    other hits are prose comments, which D5 leaves alone because they cite no line number.
- **CSS `@import` is safe to adopt.**
  - There is no `postcss.config` and no `css.transformer` in `frontend/vite.config.ts`, so Vite's built-in `@import`
    inlining applies.
  - No script or guard in the repo handles or forbids `@import` (grep found 0 hits).
  - D6(f)(3), the built-CSS identity check, stops the work on any difference. A failed inline therefore fails loudly
    and cannot ship.
- **The outputsService comment fix has real targets.** `outputsService.ts:18` and `outputsService.test.ts:2` both
  name `helio-mcp/src/context.ts`, and `helio-mcp/src/contextBuild.ts` exists.
- **Can D6 fail when behaviour changes?** I walked each class of change:
  - **A lost or duplicated test** fails D6(a), the title multiset grouped per original.
  - **An edited assertion or body** fails D6(b), the whitespace-normalised leaf text plus the `expect(` counts.
  - **A dropped mock, hook or bare setup call in one part** fails D6(b)'s per-part, per-scope set (arms 2, 3 and 5).
  - **A lost export** fails D6(c).
  - **Changed action types, `typePrefix`es or factory values** fail D6(e).
  - **A reordered or edited reducer case** fails D6(e2), the ordered `addCase` leaf text.
  - **A CSS cascade change** fails D6(f), the part concatenation plus the built-CSS identity.
  - **Plumbing-class extractions** (PanelList, usePanelData, buildChartOption) are reviewed hunk by hunk from
    `allowed-diffs.txt`, backed by full jest, e2e and the two-theme visual check.
  - I found no route by which a behaviour change passes every arm, except the hook-order gap in note 2, which needs
    an explicit D4 violation.
- **Scope and AC coverage.**
  - The plan covers all 26 files (6 source, 2 CSS, 18 tests); the JSON fixture is excluded, as ruled.
  - Every HEL-1947 AC maps to D6/D7: before/after counts, the no-behaviour-change proof, the gates with the test
    count, title retention and the two-theme visual check, and listing the folded tickets.
  - The parent epic's number does not appear in the planning artifacts.

### Verdict: CONFIRM

All four prior rounds' change requests are closed in substance, and the latest revision introduced no contradiction.
The D6 evidence plan has a failing arm for every behaviour-change class I could construct. Each gap below is either
fail-loud (typecheck or a red script) or needs the executor to break an explicit D4 rule. None of them lets a
behaviour change through silently, and none makes a correct split fail undetectably by construction.

### Non-blocking notes

1. **Name `it.each`/`test.each` as test leaves in D6(b).**
   - At base, `it.each` appears in 6 of the 18 files: PanelList :394, FormFieldControl :491, PanelCardHeader.refreshFullscreen
     :142/:302/:320, usePanelData.restoreMarker :209/:223/:348/:364/:392, buildChartOption.timeAxis :358, and
     InsightPanelBody :418.
   - An AST script that matches only a bare `it`/`test` identifier as the callee would classify
     `it.each(...)(title, fn)` as "a bare call statement other than `describe`/`it`/`test`", which is a setup leaf.
     It would then demand the test in every part and deduplicate copies of it.
   - This fails loudly against D6(a)'s multiset, so the executor will notice. Telling the script author up front that
     any callee rooted at `it`/`test` (`.each`, `.skip`, `.only`, `.todo`) is a test leaf saves a cycle.
2. **The per-part check compares sets, not order.**
   - D4 requires hooks and bare calls to be repeated "in place and in the original order". D6(b)'s per-scope check is
     a set comparison, so a part that swaps two same-kind hooks in one scope would pass. One example is the
     file-level `beforeEach` versus the hooks `ownDashboardsInThisFile` registers.
   - Making the per-scope check compare the ordered sequence of setup leaves (a subsequence of base order) would close
     this cheaply. It needs the executor to break an explicit rule first, so it is not blocking.
3. **An (M) declaration whose body reads an (R) declaration cannot move verbatim to a `test/` module.**
   - Example: `FormPanelView.test.tsx`'s file-level `renderReady` (:70) reads `fetchDatasetSchemaMock` (:41). That
     mock is (R) because the describe's `beforeEach` at :80 reaches it.
   - At base, `renderReady` is used only inside the first describe (:109-337), so it most likely stays in one part
     and never becomes (M).
   - If a boundary does put it in two parts, the verbatim move fails typecheck (loud). The natural repair is to
     repeat it in each part. D6(b) accepts that (a byte-identical file-scoped declaration is deduplicated), but it
     contradicts (M)'s "never copied".
   - Suggested reading for the executor and evaluator: a file-level declaration that reaches an (R) declaration is
     itself (R). Record any such case in `serial-check.txt`.
   - `InsightPanelBody`'s `mockApi` reads `http`, but `http` is not reached by a hook or a mock factory. Both can move
     as (M), and the chain closes.
4. **Size.** This is still one large sonnet run (26 files, about 16k lines). D7's committed groups keep a resume
   cheap, and the ticket already allows escalating with a proposed split by feature folder.

### Gate defect check (CON-160)

I used no mtime-based evidence. Every claim rests on file lines and grep output that I read at 64a64faed.
