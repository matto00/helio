## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed at HEAD 6c2a8d73f3579ed4ac456217ebba6676525a877a; the change directory is still untracked. No test was run at this gate.
Everything below comes from reading the code, plus one read-only parse of the stylesheets with the installed PostCSS.

### What I verified (with evidence)
- **Theme rules.** The parse finds 36 rules that name `data-theme` under `frontend/src`. They set colour, image, shadow,
  `color-scheme` and colour tokens; the only other property is `display` in `landing/landing.nav.css`. The design's claim is true.
  No `prefers-color-scheme` rule exists in the stylesheets, and `index.html` only sets the attribute.
- **Dashboard background (G2).** I read `hel2103`, `support/hel2103-banner.ts`, `hel2083-image-tinted-rows`, the `hel2029` files and
  the other two `hel2083` files. The error-plate test and `hel2103` measure the same element, tint and contrast, so the replacement is
  sound in principle. As written it does not work: change request 1.
- **Dialogs (G3).** No stylesheet media query lies at 375-390 px wide or 812-844 px high (single-line queries searched). 375x812 is a
  fair stricter choice.
- **Home (G4, G5).** The present sentence is one line from 431 px in the larger size. Both flat-fill tests, (c) light and (d) dark, call
  the painted-bar check, so the bar's pixels are still seen in both themes.
- **Phone sweeps (G6).** `e2e-slow.yml` runs the 390 and 768 files whole, its guard fails on a skipped test, and its backend starts
  through `scripts/e2e-backend.sh start`, which sets the test hooks. So `resetRateWindow` works there too.
- **Screenshot tests (G7).** I read all ten rows. The access assertions in `hel2077`, `hel2094` and `hel2096` are in the grantee tests or
  in the one copy that stays.
- **Access and secrecy (R5).** `hel1744` (no model, token or cost figure reaches the public page) and `hel1746` (viewer has no pin,
  free user sends no ask) make every such assertion in each copy, so light desktop plus dark phone loses none.
- **Waits (G8).** The throttle is 30 s. `tabsBrowserTriggers.test.ts:56` covers the 2-minute timer, so the browser tests may stop
  waiting for it.
- **Flaky tests (G10).** `CommandPalette.tsx:55` sorts by the declared order, and the jest test feeds an out-of-order list.
- **Faults.** Each group has a product fault that can be planted. G2's plan would not show its own gap: change request 1.

### Stated selection criterion
"A test keeps both themes if any assertion reads a colour, contrast, luminance or painted pixel, or a style that the theme rules above set."
"One theme: light. Four combinations (theme x size) become two: light at 1280, dark at the phone size."
"If no remaining test turns red, restore a copy."

### Verdict: REFUTE

### Change Requests
1. **G2: the white image cell would silently test the black image.**
   `hel2103-gradient-error-banner.spec.ts:44-46` uploads one image per group, `group.cells.find((c) => c.image)`, and lines 64-65 give that
   id to every image cell in the group. With the planned "black image, white image" in one group, the white cell shows the black image
   again and passes. The eight `hel2083` error-plate tests, four of them on a white image, are removed because of that cell, so the white
   case would have no check. The planned fault (remove the plate) would not reveal it, because other cells go red.
   Revise G2 to say: upload one image per image cell; record a fault run in which the white cell itself goes red (its failure
   message names the cell); and prove that the two cells used different images, for example different upload ids or a sampled canvas pixel.
2. **G11: the guard's rule for custom properties leaves two ways to pass a size.** This guard is what replaces the second theme,
   so its rule has to be exact.
   - **Aliases.** The theme blocks contain `--app-info: var(--app-accent)`, `--app-danger: var(--app-error)` and
     `--app-danger-surface: var(--app-error-surface)`, so the test must accept some `var()` values. The design does not say which. If any
     `var()` passes, `--card-pad: var(--space-4)` in one theme passes. State that an alias passes only when the token it
     points to is itself a colour, image or shadow (followed to its end), and that an unresolved alias fails.
   - **Percentages.** "A percentage used in a colour mix" does not say how use is decided. There is one such token today,
     `--panel-secondary-text-mix`, and it reaches the mix through another alias. List it by exact name, like the landing exception, and
     fail every other percentage.
   Add both to the bad-CSS cases: a `var()` alias of a size token, and an unlisted percentage token.

### Non-blocking notes
- **G2 phone cells.** In `hel2029-backgrounds-render` only the flat cases check the modelled pixel. Make at least one of the two kept
  390 cells a flat, scrimmed one (twilight in light or paper in dark).
- **G3.** `suite.ts` uses `VIEWPORTS[0]` and `VIEWPORTS[2]` for the popover tests. With two sizes left, index 2 is undefined.
- **G4.** The dark Home files hold tests that are not dark copies: a light load test with other type styles, the long-sentence test
  and the font-swap test. Do not delete those files whole.
- **G5.** When one page covers both `os` and `off`, turn the operating-system setting back off before `off`, or that case proves
  nothing.
- **G6.** `ci.yml` (about line 885) and `e2e/README.md` (about line 292) also describe the gate. Only the 390 short-name sweep still
  requires that each step sheet had controls to measure (`allowEmpty` is true in MAXIMAL), so keep that.
- **G8.** Keep the last-refresh time per page, not per module, and clear it after a page load. `resetRateWindow` clears only
  the general limit; its header says the draft-preview and source-fetch limits are separate, so include those when measuring.
- **G9.** The same reading applies to `hel1582` "Modal motion": it asserts the backdrop's colour, so record the R1 decision for it.
- **G11.** If a small scanner is used instead of PostCSS, it must handle comments that contain theme selectors and quoted data URIs.
- **G12.** The 768 C8 test keeps its title but is skipped on pull requests, so the table would keep about 99 s for a file that takes
  none, and the halved 375 MAXIMAL would keep its old time too. Add both to the list of known overestimates.
- **R5.** `hel1028` protects against lost layout changes. Dropping its second theme is fine; mark it in the ledger as data loss.
