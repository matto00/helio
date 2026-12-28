# Design

Source of the cuts: the audit report (`.concertino/scratch/driver/test-audit/browser/report.md` in the main checkout; the exact
cut list is `work/prop.py` beside it, CI medians per test in `work/med.json`). It was made by reading, so every claim is
checked before a cut.

## Claims checked at planning (main 6c2a8d73f)

- 36 stylesheet rules depend on `data-theme`; they set only colour, image, shadow, `color-scheme` and colour tokens. One
  exception: `landing/landing.nav.css` hides the light or dark picture (`display: none`). Confirmed by running the parser.
- In TypeScript the theme reaches only colour code (`useTheme` callers: chart options, appearance editors, panel grids).
- `CommandPalette.tsx` SORTS groups by `SECTION_DISPLAY_ORDER`, and `CommandPalette.test.tsx:205` proves the order from an
  out-of-order list. So the order is no longer a timing outcome.
- `refreshChangeSignals` on a visible page is throttled to 30 s (`tabsBrowserTriggers.ts:30`); the 2-minute timer is what the
  slow "changed dot" tests really wait for.
- The six Home widths 605-613 guard a sentence that is no longer in the product; the present one is one line from 431 px up.
- `hel1582-sweep-768.spec.ts` is already in the weekly run as a whole file, so gating its C8 test is enough to move it.
- NOT yet confirmed (needs a run, task 2): the two faulty tests.

## Rules for every cut

R1. **Theme.** A test keeps both themes if any assertion reads a colour, contrast, luminance or painted pixel, or a style that
the theme rules above set. If only some assertions in a file do, those keep both and the rest go to one theme. Being on the
audit's list is not proof: read each file's assertions first and record the reason in the ledger. If a real size difference
between themes is found, that screen keeps both.
R2. **Which copy stays.** One theme: light. Four combinations (theme x size) become two: light at 1280, dark at the phone size.
R3. **Titles.** A test that stays keeps its exact title and file, so recorded CI times still match it (`weights --list`). Only a
test whose content really changes gets a new title.
R4. **Fault proof.** For every reduced file (and each separate check inside it that lost copies) plant the fault that check
exists for in the product source, run only the remaining tests, see red, then revert. A fault in the test's own expectation
does not count. If no remaining test turns red, restore a copy. One planted fault may serve several files if each file's own
test is seen red for it.
R5. **Protected subjects.** No check of sign-in, permission, row-level security, secrets, billing or data loss is removed.
For tests that touch sharing or roles (`hel1744`, `hel1746`, `hel2077`, `hel2094`, `hel2096`) only a second theme or a
picture-only copy may go, and only when the kept test makes every assertion the removed copy made about access. These rows are
marked "access" in the ledger; `hel1028` rows are marked "data loss" (only its second theme goes). When in doubt keep the test and list it for the owner.
R6. No product code stays changed. No change to `registerAndLogin`, `uiLogin`, `support/auth.ts` or `support/isolateLivePage.ts`.
R7. No new browser file and no new browser time beyond what replaces removed tests. The PR's net browser time must fall.
R8. Remove code that a cut leaves unused (constants, helpers, imports, comments that describe the old matrix).

## The groups

**G1. One theme (audit item 2).** The files in the audit's table for proposal 2 plus those in `prop.py` under `H`. Loops inside a
test that run both themes run light only. Not included: `hel1668-phone-sheet` item 5, the "measure" tests of
`hel1583-mobile-dashboard`, the contrast tests of `hel1583-glass-nav`, all contrast and focus guards.

**G2. Background contrast (item 3).** All keep both themes.
- `hel2103`: cells become default, worst gradient (black to white), one texture (grain), one colour (saturated), black image,
  white image, at 1280 in both themes, plus one phone case per theme holding the background that fails without the plate in that theme (light: the worst
  gradient; dark: the saturated colour, because the gradient passes there without the plate). The recorded-only
  `GRID_ONLY_CELL` (asserts nothing) goes. The white image is new: it takes over from the next item. Today the spec uploads ONE
  image per group and gives it to every image cell, so a white cell beside a black one would show black: upload one image per image
  cell, and make each cell assert that the shell paints its own image (the two upload ids differ and the painted canvas beside the
  banner is dark or light accordingly). Fault runs: the plate removed with only the white cell run in dark (in light, white is too near the theme base to go red), so that cell itself is seen red; and
  both cells given the same image, seen red.
- `hel2083-image-tinted-rows` "panel-list error plate" (8) goes: `hel2103` measures the same element for the same contrast.
  First compare the two assertion sets; anything only the removed test asserts moves to `hel2103`.
- Same file, cross-filter plate: 1280 only, all four image x theme cells stay.
- `hel2029-backgrounds-render`, `-scrolled`, `-pinned`, `hel2083-image-readability`: 1280 keeps everything; at 390 two cells stay,
  one per theme, chosen so both a scrimmed and an unscrimmed (or black and white) case stay; one kept `render` cell is a flat, scrimmed one. `hel2083-image-plates` share view at 390:
  two cells, black light and white dark. Its "phone plates" tests exist only at 390 and all stay.

**G3. Dialog scroll (item 5).** `375x812` dark and `1280x800` light. 375 is the smallest phone: narrower and shorter than
390x844, so text wraps more and content overflows sooner, and no stylesheet breakpoint lies between 375 and 390. The audit
proposed 390; 375 is the stricter of the two at the same cost. Dark at the phone keeps one dark pass. All 22 dialogs stay.
The popover tests keep 375 and 1280 (they index `VIEWPORTS[0]` and `[2]`: adjust).

**G4. Home load (item 6).** Widths 375x667, 375x812, 430, 431, 480, 540, 620, 1024, 1280, 1440: the six at 605-613 become one at 431
(first width where the present sentence is one line in the desktop size). Light only, both load orders. The other tests in the four spec files are read
one by one under R1; the dark files also hold tests that are not dark copies, so none is deleted whole without that. Check that a fault in the placeholder rule for 605 px and up goes red at a width that stays (620); if not, R4 brings a
width back. If 431 shows a product fault, stop and report it.

**G5. Home placeholder (item 9).** 44 tests become 4: (a) light: open once, resize through all `WIDTHS`, bar count and style at
each; (b) light, reduced motion: resize through the geometry widths plus 1280, then Serif and Mono at 1280, bar look at each;
(c) light and (d) dark: flat fill under `os` and `off` reduced motion at 500 px in Mono (this one reads a colour, so both themes).
Turn the emulated OS setting off again before `off` is tested on the same page. Wait for the layout to settle after each resize, by a measured condition and not a fixed sleep. Dark keeps the shimmer's own check only if R1 says it reads a theme colour.

**G6. Phone sweeps (item 8).** `hel1582-sweep-375-c8.spec.ts` goes; the 390 C8 sweep (short names) and the 375 MAXIMAL sweep (long
names) stay on pull requests. MAXIMAL at 375 runs light only on pull requests; with `HELIO_E2E_SLOW=1` the sweeps keep both themes. C8 at 768
gets the same `HELIO_E2E_SLOW` gate as MAXIMAL. Correct the comments in `e2e-slow.yml`, `hel1582-sweep-*`, `sweeps.ts`, `floor.ts`.
Editing `e2e-slow.yml` also makes the pull request run it, which proves the move.
Who sees a weekly failure: GitHub mails the person who last edited the schedule (the owner); no other alert exists. The 30-minute
limit leaves room (runs take 7 to 11 minutes and already include this sweep).

**G7. Screenshot-only tests (item 4).** The ten rows of the audit's table. Before each removal compare every assertion in it with the
named keeper; an assertion found nowhere else moves to the keeper. One phone case each stays in `hel2077` and `hel2094`, one case in `hel2096`.

**G8. Waits (item 7).** The three "changed dot" tests wait out the 30 s throttle instead of the 2-minute timer; the helper waits only the
part of the 30 s that is left (kept per page), and asserts that the request came. `hel1582` pauses (6 s x 6, 8 s x 4, 8 s x 2) become `resetRateWindow`, which needs the
test-hook backend; first measure requests per 60 s without the pauses, because a pause that is not needed at all should just go. The reset clears the general limiter only, not draft-preview or
source-fetch: if a pause drains one of those, it stays.

**G9. Two faulty tests.** First a run that proves each fault (log the state of the output-history dialog when it is measured; time the
swallowed wait in `mode.ts`). Fix: `cases.ts` waits for the loaded list or its empty state before returning; every other case is checked for the
same fault by the same log. `mode.ts` reopens the pipeline with a wait that can succeed (the first row, then the expected titles) and the `.catch` goes.

**G10. Two flaky tests.**
- `hel516:239`: the five-load test goes. The jest test `CommandPalette.test.tsx:205` proves the order whatever the registration order. One
  assertion of the full declared order is added to an existing test that already opens the palette on a fresh load, so a real boot is still checked at no
  extra load. Fault: remove the sort in `CommandPalette.tsx`, and separately reorder `SECTION_DISPLAY_ORDER`; the jest test goes red for both and the browser assertion at least for the second.
- `hel2269:107`: wait for the six cards to be on the page, then poll for six streams. Measure under CPU throttling (`support/cpuThrottle.ts`) where the time goes, before and
  after. If the streams still open late, the limit is derived from that measurement. Fault: make a stream wait for a free connection before the comparison read
  (or whatever its own ticket, HEL-2269, reverted for red) and see it fail.

**G11. The stylesheet guard.** `frontend/src/theme/themeSizeParity.css.test.ts`. It parses every `.css` file under `frontend/src` with PostCSS and looks at each rule
whose selector names `data-theme` or that sits in a `prefers-color-scheme` query, nested rules included. Allowed: paint properties by name (color,
background family except size and position, `*-color`, box-shadow, text-shadow, fill, stroke, color-scheme) and custom properties whose value is a colour, gradient, image, shadow, or a
colour keyword. A `var()` value passes only when the token it ends at (followed through every definition in the stylesheets) is itself a colour, image or
shadow; an alias that cannot be resolved, or that ends at a size, fails. Percentages and bare numbers fail; the one that exists, `--panel-secondary-text-mix`, is listed by exact name. Everything else fails and names file, selector and property. The one landing exception is listed by exact file, selector and property.
It must fail if it found no theme rules at all. PostCSS is not a direct dependency today; if the repo has no parser it may import, use a small brace-aware scanner in the test, not
a new dependency. The test includes cases that feed it bad CSS (a padding, a font-size, a size token, an alias to a size token such as `--card-pad: var(--space-4)`, an unresolved alias, an unlisted percentage, a border-like value such as `2px solid var(--app-accent)`, a rule inside `@media`) and expect a finding.
Limits, stated in the test: it does not see sizes set from TypeScript by theme. There are none today.

**G12. Shard weights.** After the last code change and the merge of main, regenerate with `node scripts/e2e-shard.mjs weights --list`, using
the recorded reports of the runs in the table's header (local copies: main checkout `.concertino/scratch/HEL-2263/new/art`, which holds 57
of 59; fetch 51988566645 and 52170120636 or say that they are left out) and the leg options HEL-2263 used. Runs of 14 and 17 legs are never mixed.
- The script keeps a result on its file when the title is gone but the file still exists (`attribute.mjs`, meant for renames), so removed tests would
  still be counted. Therefore: make filtered copies of the reports in scratch, without the results whose exact file and title are in the removed list (the
  difference of the two `--list` outputs, before and after), and run `weights` on those. The tool and its rename rule do not change.
- Check: the table's total falls by the removed tests' recorded median seconds, within rounding; the figures go in the evidence.
- A file whose titles are all new (`hel1749`, perhaps `hel2103`) has no result left and gets no row, so the planner uses its default (75th
  percentile). Kept tests that became shorter (loops, waits) and the gated 768 sweep (about 99 s) keep the old time: that errs high until the next
  regeneration. The README line that says a deleted test is dropped is corrected: only when its file is deleted too.
- The leg count does not change here. `plan` before and after goes in the evidence.

## Measuring

Same machine, 2 workers, `nice -n 19`, JSON reporter, load average noted at the start and end of each batch. "Before" is main's version of
exactly the files this change touches; "after" is the same set on the branch. A batch stays under 10 minutes. Backend with the CI
test hooks on, or the waits in G8 measure wrongly. The CI estimate comes from the CI medians in `med.json`, separately.

## Evidence

In this change directory: `ledger.md` (one row per removed copy: test title, CI seconds, kept test, reason, access mark), `faults.md` (one row per planted fault:
group, file, the edit, the test that went red, first error line, name of the saved output), `timing.md`. Raw runner output is saved by the runner under
`.concertino/runs/HEL-2299/evidence/` in the main checkout, never retyped. Pictures are not committed.

## Risks

- A fault in one theme only, by size: G11 catches it. By TypeScript: not caught, stated.
- A background fault only at phone width with a background not kept: accepted by the owner's decision.
- 768 px touch faults found up to a week later: accepted by the owner's decision.
- One theme may hide a flake that only the slower theme showed: none known.
