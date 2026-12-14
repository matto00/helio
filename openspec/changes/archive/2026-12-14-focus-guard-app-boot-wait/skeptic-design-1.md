## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed HEAD dabd60aa3ecd51ddced41e162b4e6c66f1321f74 (branch task/focus-guard-boot-wait/HEL-2124; change dir is untracked planning output).

### What I verified (with evidence)

- **Spawn-cwd guard:** `assert-cwd.sh` printed `READY ambient=... branch=task/focus-guard-boot-wait/HEL-2124`.
- **Helper exists as described:** `e2e/support/appBootWait.ts` exports `APP_BOOT_TIMEOUT_MS = 30_000` and
  `gotoAndAwaitAppBoot(page, url)`, which registers `waitForRequest(GET /api/auth/me)` before `page.goto(url)` and
  throws a messaged error. `ThemeProvider.tsx:108` sets `document.documentElement.dataset.theme`.
- **focus-presence-guard ground truth:** 397 lines. The only navigations are `page.goto` at 168, 270 and 275, and
  `toHaveAttribute("data-theme", theme)` is at 276 on the default window. This matches design D1 exactly. Adding one
  import line and swapping three call expressions gives 398 lines, under the ~400 limit from CONTRIBUTING.md:24.
- **Contrast guard call sites:** `routes.ts:41/42`, `cell.ts:141` (cell.ts has no data-theme assertion, only a comment),
  `state-surface-contrast-guard-narrow.ts:124/125`, `overlays-chrome.spec.ts:45/46, 130/131` and
  `hel2111-contrast-guard-boot-wait.spec.ts:36/37` all use the helper as the nearest navigation before data-theme.
  The overlays-chrome spec's later plain gotos are not followed by a data-theme wait. So the proposed rule finds
  exactly one violation on the unmodified tree, `focus-presence-guard.spec.ts:276`, which supports the red-first
  claim in D5.
- **Scope rule:** the path-contains-`guard` scope matches 26 files under `e2e/`, including `prod-build.guard.ts`,
  `support/dbGuard*.mjs`, `hel520-...guard.regression.spec.ts` and `hel1585-...guard-preconditions.spec.ts`. None of
  them contains a data-theme wait, so the scope adds no false positives. `appBootWait.ts` is outside the scope and is
  also listed in EXEMPT.
- **Comment stripping preserves strings:** `stripComments` (`check-e2e-evidence-paths.mjs:25`) blanks comments and
  keeps string-literal contents. The `"data-theme"` argument survives, and the comment mentions (focus-guard:273,
  hel2111:6, cell.ts:123) are removed. So selftest case (g) is meaningful.
- **Sibling form and wiring:** `check-e2e-user-cleanup.mjs` (+ selftest) has the described shape: EXEMPT set,
  reviewed-marker regex, `checkSource(rel, raw)` export, file:line messages. It is wired in `package.json:56-57`,
  `.husky/pre-commit:24-25` and `ci.yml:158-159` inside the `frontend` job (job starts at line 21).
  `check:precommit-ci-parity` exists (`package.json:48`, `ci.yml:171`).
- **AC coverage:** AC1 is covered by D1/task 3.1. AC2 (static check, red by mutation, helper not flagged) is covered by
  D2/D3/D5 and tasks 1.1-1.2 and 3.3: selftest case (k) mutates the real file, (i) feeds the real helper, and a
  stubbed `checkSource` proves the selftest can fail. AC3 (green, runtime not grown) is covered by D6 and tasks 2.1,
  4.1 and 4.2, with a median plus per-run spread over 3 runs each before and after.
- **Brief items:** the HEL-2111 archive exists (`2026-12-13-contrast-guard-app-boot-wait`). The HEL-2119 archive
  (`2026-12-13-mid-width-pipeline-contrast-cell`) exists. The design adopts its boot-helper call-site context.
- **Placeholders:** none. There is no TODO or TBD, and every decision is concrete (regexes named, message text given,
  selftest cases enumerated).
- **Contract deltas:** none needed. This is a test-only change with `skip_specs: true` in `.openspec.yaml`.

### Verdict: CONFIRM

### Non-blocking notes

- **Proposal/design wording mismatch:** proposal "What Changes" says "both navigations in the per-view test body"
  (270, 275). Design D1 and task 3.1 say all three (168, 270, 275). The implementation should follow D1 (three). Align
  the proposal wording at archive time so the archived record does not contradict itself.
- **Known blind spot (accepted in design Risks):** a guard spec could still do `page.goto(route)` and then call a
  data-theme assertion wrapped in a support file whose path lacks "guard". The wrapper's file has no navigation (case l,
  not flagged), and the spec has no literal data-theme token. Worth one sentence in the script header next to the
  path-scope caveat.
- **"Same call" detection for `timeout:`:** in the explicit-timeout rule, the extent of a multi-line call is
  heuristic. Keep the selftest case (f) fixture multi-line so the heuristic is actually exercised.
- **File size:** the new selftest (12 cases plus the real-tree run) is also bound by the ~400-line limit. Keep fixtures
  compact or split it.
