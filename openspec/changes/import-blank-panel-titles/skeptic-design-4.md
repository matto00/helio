## Skeptic Report — design gate (round 4, skeptic-design-4.md)

Reviewed at HEAD 5461378083b5d878c97ab3bd45ee053cda281dec. There is no implementation yet. The change dir is untracked.

### What I verified (with evidence)

- **Spawn guard:** `assert-cwd.sh` returned `READY`. I read the lane constraints and followed them: no .env reads and no servers.
- **Create rule:**
  - `RequestValidation.scala:37` defines `DefaultPanelTitle = "Untitled Panel"`.
  - `normalizePanelTitle` (lines 48-49) calls `normalizeText` (lines 149-150), which trims a title and gives a blank one the default. It never refuses.
  - This matches design Context and D1.
- **PATCH rule:** `PanelServiceHelpers.resolvePatch` (lines 22-24) trims the title and refuses a blank one with `"title must not be blank"`. This is confirmed.
- **Import sites:** both pass `entry.title` through unchanged, which is the bug as described.
  - `DashboardSnapshotImport.scala:99` (validation build).
  - `DashboardSnapshotRepository.scala:185-195` (the write; the returned `newPanels` are the response).
  - The single import entry point is `DashboardService.importSnapshot`, which calls `snapshotImport.importSnapshot`. There is no other import path.
- **Duplicate (D5):** `PanelMutationRepository.duplicate:49-68` uses regex `^(.*)\s+\(copy(?:\s+(\d+))?\)$` and `base = baseTitle(source.title)`. I traced the ordering claim by hand:
  - Stored `" (copy)"`, strip first: base `""`, normalized to `"Untitled Panel (copy)"`.
  - Normalize first: `"(copy)"`, no match, so `"(copy) (copy)"`.
  - Current code: base `""`. The source's own `" (copy)"` is in `existingTitles`, so the result is `" (copy 2)"`.
  - So task 3.5(a)'s legacy case is red on current code and red under the wrong ordering, as tasks 3.4/3.5 claim. The round-3 CR2 is addressed.
- **Inverses (D6):** both send `title = Some(prior.title)` through the PATCH rule, so a stored-blank prior is refused today. These are the only `UpdatePanelRequest(...)` constructions that carry a prior title. The others (`FirstRunDashboardService:173` and the protocol reader) do not.
  - `PatchSetApplyRollback.scala:328-333` (`fullPanelInverse`, applied at line 81).
  - `PatchSetUndoInverse.scala:63-69`, applied at `PatchSetUndoRestorers.scala:37`.
- **Spec deltas:** `patch-set-apply` and `patch-set-undo` deltas now exist, each an ADDED requirement with a scenario recording the restore exception. Round-3 CR1 is addressed. `openspec validate import-blank-panel-titles --strict` printed `Change 'import-blank-panel-titles' is valid`.
- **AC coverage:**
  - AC1 (import rule plus a recorded decision): D1 defaults rather than refusing, with the reason given (create's rule, and an export of a stored blank title must still re-import). Stored blanks still render: D3.
  - AC2 (no blank labels): D3, the D4 sweep, and task 2.4's re-grep.
  - AC3 (red tests): backend 3.1 and frontend 3.2, each stated red on current code.
- **Frontend sweep spot-checks:**
  - `PanelCardHeader.tsx:142-143` heading and `:214` `` `${panel.title} panel actions` ``.
  - `GroupRenderer.tsx:17` (a `titles` map where `??` lets `""` through) and `:29`.
  - `GroupEditor.tsx:66` `titleOf` and `:193` `p.title || "Untitled panel"` (whitespace leaks).
  - `entries.ts:10` `str` treats only `""` as absent.
  - `PanelDetailModal.tsx` is 395 lines; the design's risk note on this is accurate.
- **Independent grep** of `(panel|p|member|item|...)\.title` in non-test `frontend/src` found these sites outside D4. None builds a blank label:
  - `storyGroups.ts`/`storedGroups.ts` build story group titles that are rendered by the D4-listed Story* sites.
  - `RemovedPanelCard.tsx:103` and `usePanelDetailEditState.ts` hold raw edit state.
  - `panelsSlice` and `panelPayloads` are state plumbing.
  - The command palette items are not panels.
  - Task 2.4 makes the executor re-run the grep.
- **Cross-feature import:** the helper is imported from `features/sources` and `features/dashboards`. That is allowed: `PublicPanelBody.tsx` already imports from `../../panels/...`.
- **Test setup:** `PatchSetApplyServiceSpec.scala` (309 lines) has the rollback-failure device that task 3.5(c) reuses.

### Verdict: CONFIRM

### Non-blocking notes

- The existing `openspec/specs/panel-duplication/spec.md:7,11` says the copy has "the same `title`". The code already appends `(copy)`, so that requirement is stale independently of this change. The new ADDED delta does not contradict the code. If the executor touches the spec, a MODIFIED delta clarifying the `(copy)` naming would tidy this up, but it is optional.
- D5 now says titled panels are unchanged "except that the base is trimmed", which resolves the round-3 wording nit.
- Two forms of the default title are accepted in design Risks: `"Untitled Panel"` (stored) and `"Untitled panel"` (displayed). The final-gate reviewer should check that a stored `"Untitled Panel"` is shown as-is and not double-processed. The helper only replaces blanks, so it should be.
