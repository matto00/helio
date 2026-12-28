# HEL-2299: Browser tests: one theme for layout checks, fewer repeated sizes, no screenshot-only tests

## Description

Owner approved, 2026-12-27, after the test audit (HEL-2297). Expected saving: about 42 runner minutes per CI run.

* One theme for layout and behaviour tests, about 16 min. Colour and contrast tests keep both themes. Add a small test that fails when a style changes size in only one theme.
* Fewer repeats of the same check, about 19 min: dashboard background contrast, dialog scroll (2 of 6 size and theme combinations, all 22 dialogs stay), home loading, the home placeholder, and the phone pipeline sweeps (the 768 sweep moves to the weekly run).
* No tests that only take screenshots, about 4 min. One phone case each stays in hel2077 and hel2094.
* Outdated waits, about 3 min.

Fix two faulty tests on the way:

* e2e/support/modalScrollExtent/cases.ts: the output history dialog is often measured while it is still loading.
* e2e/support/hel1684-draft-structural/mode.ts: 15 tests seem to wait 5 seconds for text that cannot appear, and ignore the error. Confirm this first.

Comment 1: also fix e2e/hel516-palette-quick-create.spec.ts:239 (five page loads inside the 30 s limit). First check whether a cheaper test can prove that the order is fixed. If the browser test stays, use fewer loads rather than only a longer limit.

Comment 2: also fix e2e/hel2269-run-while-stream-opens.spec.ts:107 (six streams within 5 s right after page.goto; none had opened on a slow runner). Likely fix, to be checked: wait until the cards have loaded.

## Acceptance Criteria

- AC1: the time before and after is measured (this machine, same worker count, load noted), with the CI estimate given separately.
- AC2: every removed copy is listed with the test that still covers it.
- AC3: a deliberate fault in each reduced group still turns a remaining test red.
- AC4: no sign-in, permission, row-level security, secrets, billing or data-loss check is removed. If one seems removable, it is kept and listed for the owner.
- AC5: a small stylesheet test (jest or script, not a browser test) fails when a style changes size in only one theme.
- AC6: the two faulty tests are confirmed by a run, then fixed.
- AC7: the two flaky tests are fixed without a bare limit raise, and each still turns red for its own fault.
- AC8: the 768 sweep runs in the weekly run (`.github/workflows/e2e-slow.yml`), not in PR CI.

Out of scope: product code, sign-in helpers (HEL-2300), the nightly/release run (HEL-2306), other lanes' branches.

origin_kind: followup
origin_ticket: HEL-2297
