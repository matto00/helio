## Context

See proposal.md (Why). Ground truth on main dabd60aa3:

- `e2e/support/appBootWait.ts` (HEL-2111) exports `gotoAndAwaitAppBoot(page, url)` and `APP_BOOT_TIMEOUT_MS` (30 s):
  it registers `page.waitForRequest(GET /api/auth/me)` before `page.goto(url)` and throws a messaged error if boot is
  late. `ThemeProvider` sets `html[data-theme]` in the same first commit that issues that request, so after the helper
  returns the `data-theme` assertion's default window covers only the theme, not app boot.
- `e2e/focus-presence-guard.spec.ts` (397 lines) has three plain `page.goto` calls in its per-view test body: line 168
  (`/dashboards`, after the cookie handoff), line 270 (`/dashboards`, before the theme write) and line 275 (`route`),
  followed at 276 by `expect(html).toHaveAttribute("data-theme", theme)` on the default 5 s window. That is the
  HEL-2111 weakness.
- Contrast guard call sites already use the helper: `support/state-surface-contrast-guard/routes.ts:41`, `cell.ts:141`,
  `support/state-surface-contrast-guard-narrow.ts:124`, `state-surface-contrast-guard-overlays-chrome.spec.ts:45,130`.
  The overlays-chrome spec also has later plain `goto`s (48-99) with no `data-theme` assertion after them.
- `e2e/hel2111-contrast-guard-boot-wait.spec.ts` uses the helper (line 36) before its `data-theme` assertion.
- The repo's form for e2e static checks: `scripts/check-e2e-user-cleanup.mjs` + `.selftest.mjs` (comment-stripped
  scan via `stripComments` from `check-e2e-evidence-paths.mjs`, a reviewed-marker escape, file:line messages), each
  wired as `package.json` `check:*` scripts and run in BOTH `.husky/pre-commit` and `.github/workflows/ci.yml`'s
  `frontend` job (`check:precommit-ci-parity` enforces hook/CI parity).

## Goals / Non-Goals

**Goals:** AC1 focus-presence-guard navigates via the helper; AC2 a static check, red by mutation, that does not flag
the helper; AC3 both guard specs green with no runtime growth.

**Non-Goals:** see proposal.md Non-goals.

## Decisions

1. **focus-presence-guard edit.** Replace all three `page.goto(...)` in the per-view test body (168, 270, 275) with
   `gotoAndAwaitAppBoot(page, ...)`, imported from `./support/appBootWait`. The `data-theme` assertion at 276 stays on
   its default window (as HEL-2111 did). Update the nearby comments so they name the helper. Nothing else changes.
   The file must end at or under 400 lines (it is 397); if the edit would cross it, trim the touched comments rather
   than split.

2. **Static check `scripts/check-e2e-guard-boot-wait.mjs`.**
   - *Scope (guard files):* every `.ts/.mts/.js/.mjs` file under `e2e/` whose repo-relative path contains `guard`
     (case-insensitive; this covers `*guard*.spec.ts` and `e2e/support/*guard*` / `e2e/support/state-surface-contrast-
     guard/**`). Scope is path-based only; imports are not followed (stated in the script header).
     `e2e/support/appBootWait.ts` is not a guard file and is additionally listed
     in an explicit `EXEMPT` set, so the helper itself can never be flagged even if the scope rule later widens.
   - *Data-theme wait:* on comment-stripped source, any line matching `data-theme` inside an assertion or wait
     (`toHaveAttribute(` with `"data-theme"`/`'data-theme'`, `[data-theme` inside a selector/locator/`waitForSelector`,
     or `dataset.theme` / `getAttribute("data-theme")` inside `waitForFunction`). A multi-line call counts at the line
     of the `data-theme` token.
   - *Rule:* scanning backwards from each data-theme wait, the nearest navigation call in the same file (`.goto(`,
     `.reload(`, `.goBack(`, `.goForward(`, or `gotoAndAwaitAppBoot(`) must be `gotoAndAwaitAppBoot(`. A plain
     navigation is a violation. A wait with no preceding navigation in the file is not flagged (a support function
     that receives an already-navigated page); selftest case (l) pins this. Messages:
     `<file>:<line>: waits on data-theme after a plain <nav> at line <n>; navigate with gotoAndAwaitAppBoot (e2e/
     support/appBootWait.ts) so the window covers the theme, not app boot`.
   - *Also a violation:* a data-theme wait with an explicit fixed `timeout:` in the same call (a "longer fixed window"
     is the workaround HEL-2111 rejected), regardless of the preceding navigation.
   - *Escape:* `// e2e-guard-boot-wait: reviewed — <reason>` on the offending line, same shape as the sibling check.
   - Exports `checkSource(rel, raw)` for the selftest; CLI `node scripts/check-e2e-guard-boot-wait.mjs [root]` exits 1
     with one line per violation, 0 with a one-line OK naming how many guard files and data-theme waits it scanned
     (so a scope bug that scans zero files is visible; the selftest also asserts the real tree count is > 0).

3. **Selftest `scripts/check-e2e-guard-boot-wait.selftest.mjs`.** Fixture strings through `checkSource`:
   (a) helper navigation then data-theme assertion: clean; (b) plain `page.goto` then data-theme: red; (c) plain
   `goto` then helper then data-theme: clean (nearest wins); (d) helper then plain `goto` then data-theme: red;
   (e) `reload` then data-theme: red; (f) helper then data-theme with `{ timeout: 15000 }`: red; (g) data-theme only in
   a comment: clean; (h) reviewed marker: clean; (i) `e2e/support/appBootWait.ts`'s REAL file content under its real
   path: clean; (j) the same plain-goto source under a non-guard path: not scanned (clean); (k) the real
   `e2e/focus-presence-guard.spec.ts` with the helper call at the theme navigation mutated back to `page.goto(route)`
   (string replace on the read file): red naming that line; (l) a data-theme assertion with no navigation before it:
   clean. Case (f)'s fixture is multi-line so the same-call extent heuristic is exercised. The selftest (like every
   new file) stays under ~400 lines: keep fixtures compact. The script header names the known blind spot (a
   data-theme assertion wrapped in a support file whose path lacks "guard", called after a plain goto). Plus a real-tree run asserting zero violations and a
   non-zero scanned count. Each mutation case must be red against the check; record that a selftest that skips the
   check (e.g. `checkSource` returning `[]`) fails.

4. **Wiring.** `package.json`: `check:e2e-guard-boot-wait` and `check:e2e-guard-boot-wait:selftest`. Add both to
   `.husky/pre-commit` and to the `frontend` job of `ci.yml`, next to the `check:e2e-user-cleanup` lines; run
   `npm run check:precommit-ci-parity` to show parity holds.

5. **Red first (C12).** Before editing focus-presence-guard: write the check + selftest, run the check against the
   unmodified tree (red, naming `e2e/focus-presence-guard.spec.ts:276` and the plain `goto` at 275), and commit that
   output as `evidence-check-red.txt` in this change dir. If the pre-commit hook (which will now include the check)
   refuses the commit, keep the red as `.txt`, commit it together with the fix, and say so in the PR.

6. **Runtime (AC3).** Measure `e2e/focus-presence-guard.spec.ts` before (on the base, via a detached
   `git worktree add` in scratch or by measuring before the edit in this worktree) and after, same machine, same
   servers, 2 workers, 3 runs each, recording Playwright's reported wall time per run and the median; and the contrast
   guard spec files (`state-surface-contrast-guard-*.spec.ts`, unchanged code) once after, green. "Does not grow" is
   judged on medians with the per-run spread stated; any growth beyond the measured spread is a finding to explain
   (the helper adds one request wait per navigation, which resolves when the app issues `auth/me` -- normally before
   or as `load` fires, so no added time is expected). Evidence: `evidence-runtime.txt`.

## Gate-Chain Implications Checklist

This change adds a script to `.husky/pre-commit`.

- **What does it execute?** `node scripts/check-e2e-guard-boot-wait.mjs` and its selftest: pure Node file reads under
  `e2e/`, no network, no child processes.
- **What environment does it inherit, and from where?** The hook's shell environment; it reads no environment
  variables.
- **Does it write anything outside its own sandbox?** No. It writes nothing; output goes to stdout/stderr.
- **Does it behave differently from a linked worktree than from a main checkout?** No. It resolves paths relative to
  the script's own repo root (`dirname(fileURLToPath(import.meta.url))/..`), as the sibling check does.
- **What happens on its first run?** It scans the current tree; on a clean tree after this change it prints OK. On a
  tree where a guard spec reintroduces the plain-goto pattern it fails the commit naming file and line.

## Risks / Trade-offs

- Path-based scope (`guard` in the path) misses a guard-like spec without "guard" in its name. Accepted: it matches
  how guards are named in this repo; stated in the script header.
- "Nearest preceding navigation" is a textual heuristic; a helper call in an unrelated earlier function could mask a
  later plain navigation in another function only if no navigation lies between them, which the nearest-wins rule
  already handles. Selftest (c)/(d) pin both directions.
