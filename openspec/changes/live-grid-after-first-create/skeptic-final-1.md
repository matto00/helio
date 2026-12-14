## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed HEAD `b67ca94e3a1cf8ed693c12f3b6585f511b5ebf55` against base `4abc5f5d4882bf5a8891d3032ea9e346cbf1aacf` (resolved live via `resolve-review-base.sh`, exit 0).

### What I verified (with evidence)

- **Spawn-cwd guard:** `assert-cwd.sh` -> `READY ... branch=task/live-grid-after-first-create/HEL-2128`.
- **The branch changes no code:** `git diff --quiet 4abc5f5d4 HEAD -- e2e frontend backend schemas` exits 0. `git diff --stat` lists only files under `openspec/changes/live-grid-after-first-create/`. `git ls-files e2e | grep -c 2128` = 0, so no probe spec is tracked.
- **hel968 `:165` and hel910 `:260` (not confirmed along their own path):** the code supports the refutation.
  - Both specs `await expect(picker).toBeHidden()` immediately before the bare count (read at hel968 :163-164, hel910 :257-259).
  - `OutputPicker.tsx` `placeOutput` awaits `dispatch(createPanel(...)).unwrap()` and only then calls `onClose()`.
  - `createPanel` (`panelThunks.ts`) does `await dispatch(fetchPanels(dashboardId))` before it returns.
  - So the picker can only hide after the panels GET has settled. At that point `panelsMatchDashboard` holds and `showPanelGridSkeleton` is false. Only the leaving skeleton remains, and while it exists the DOM holds 2 items (stub plus live), so `toHaveCount(1)` cannot resolve on the stub alone.
  - The evaluator's faithful-path probe output (`.concertino/scratch/HEL-2128/eval-1-probe-output.txt`) agrees:
    - the picker was still visible 2.5 s into the hold;
    - right after the picker hid, the DOM held 2 items;
    - the bare count did not resolve while the leaving stub was held;
    - 5 unheld runs showed 0 stub-only states at or after the picker hid.
  - The executor's red probe for these two sites dropped `toBeHidden`. `probe-red.txt` and `decisions.md` now say so honestly.
- **hel968 is quarantined:** `playwright.config.ts:147` has `"**/hel968-multi-root-editor-flow.spec.ts"` in `testIgnore` (HEL-991). This is consistent with `verification.txt`.
- **hel1392 `:59` (not confirmed):** `setViewport`'s desktop branch is a bare count of 2 after `spaNavigate` back to a dashboard whose 2 panels are already loaded.
  - `showPanelGridSkeleton` (`panelListGates.ts`) requires `!panelsMatchDashboard(items, selectedDashboardId)`, so no skeleton can mount there.
  - The probe line in `probe-red.txt` agrees: `GETs fired 0`, `skeletonItems=0`.
- **hel1575 `:45` (confirmed, left unchanged under D8 fallback (c)):**
  - The pattern is real. The spec has no picker wait (read :40-46), and the probe shows `bare first inside skeleton=true`.
  - The fallback rule was fixed in `design.md` D8 before execution, and the design gate confirmed it (skeptic-design-2).
  - The trigger is "the 0 case's distance reaches the 300 case's target". The measurements in `.concertino/scratch/HEL-2128/hel1575-timing.txt` (0 case 512/579 ms, which is above 300 ms) fire it, and they match the table in `decisions.md`.
  - The reasoning holds. The spec's only red power is the create-to-reload distance. A stub can only appear after the POST response, because `fetchPanels.pending` follows `createPanelRequest`. So the current weak count still anchors on "create persisted", which is all this guard needs before its delay. Waiting for the live grid would move the 0 ms case to about 545 ms and merge it with the 300 ms case.
- **AC trace:**
  - AC1 (probe each site, keep red output): `probe-red.txt` was committed in `5621afe3a`, before the swap commit `2f9eb5526`.
  - AC2 (swap confirmed sites, leave the others unchanged with a reason): hel968, hel910 and hel1392 are unconfirmed and keep their reasons in `decisions.md`. hel1575 is confirmed but unchanged, under a planned, measured and design-gated fallback. That deviates from AC2's literal wording, but the reason is recorded and the ticket itself says this count "does not cause a false failure".
  - AC3 (`--repeat-each=10` for each changed spec): vacuous, because no spec changed.
- **Gates:** there is no source change, so lint, typecheck and jest have nothing new to judge. The evaluator re-ran lint and format:check at `b67ca94e3` and both passed. I did not re-run them, because the diff touches only openspec markdown and txt files.
- **UI:** none changed, so I did not start servers or take screenshots.

### Verdict: CONFIRM

### Non-blocking notes

- `evaluation-2.md` is untracked in the worktree (`git status` shows `??`). Commit it with the delivery.
- The PR description should state plainly that no spec changed, and that hel1575 is a confirmed site whose weak count is kept on purpose (D8 measurement).
- A possible later tightening for hel1575 that adds no delay: anchor on `page.waitForResponse` for the `POST /api/panels` instead of the bare count. This is out of scope here, and the current count is not a false-pass risk for that guard.
