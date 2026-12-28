## Skeptic Report — design gate (round 3, skeptic-design-3.md)

Reviewed at HEAD 6c2a8d73f3579ed4ac456217ebba6676525a877a; the change directory is untracked. No browser test was run.

### What I verified (with evidence)
- **G12 works.** I ran the repository's own `attribute.mjs` over all 57 local runs, with `list-merged.json` as the "before" list and an approximate set of
  144 planned removals (one-theme files, 375 C8 sweep, error plate, Home, Home placeholder). I pruned the reports in memory by exact file and title, as G12
  says. Table total: 24,259 s before, 22,709 s after, a fall of 1,550 s. The removed tests' recorded medians add up to 1,552 s. So the planned check holds.
  Examples: hel2078-desktop-unchanged 123 to 61, hel1759 128 to 66, hel1665 dark summary-first 233 to 32. Files with every title removed got no row.
- **G12, old titles.** In the files I pruned, no recorded result has a title missing from the "before" list, so the exact match misses nothing there.
- **G12, legs.** All 57 local runs have 14 reports; `ci.yml` now has 17 legs, so `--legs 14` is needed. "Runs of 14 and 17 legs are never mixed" is right.
- **G2.** Re-read `hel2103` and its support file. One image per image cell, the proof that the images differ, and the dark-only red run fit the code.
- **G4.** The added check at 620 px, with R4 bringing a width back, answers the placeholder-rule gap. The home-page spec's requirements stay true.
- **G6.** `e2e-slow.yml` runs the 390 and 768 files whole with the variable set, fails on a skipped test, and runs on a pull request that edits it. The
  e2e-slow-lane spec already names both files.
- **G10.** The jest test feeds an out-of-order list and checks the full order; the five-load test itself calls that the primary guard. `hel2269:107` polls
  right after `page.goto`, as the plan says.
- **G11.** The border-like value is now a bad-CSS case.

### Stated selection criterion
"A test keeps both themes if any assertion reads a colour, contrast, luminance or painted pixel, or a style that the theme rules above set."
"One theme: light. Four combinations (theme x size) become two: light at 1280, dark at the phone size."
"If no remaining test turns red, restore a copy."

### Prior change requests
- skeptic-design-1.md #1, one upload: "upload one image per image cell" — RESOLVED (G2: "upload one image per image cell").
- skeptic-design-1.md #1, red run: "record a fault run in which the white cell itself goes red (its failure message names the cell)" — RESOLVED (G2:
  "the plate removed with only the white cell run in dark ... so that cell itself is seen red").
- skeptic-design-1.md #1, different images: "prove that the two cells used different images, for example different upload ids or a sampled canvas pixel" —
  RESOLVED (G2: "the two upload ids differ and the painted canvas beside the banner is dark or light accordingly", and a same-image red run).
- skeptic-design-1.md #2, aliases: "State that an alias passes only when the token it points to is itself a colour, image or shadow (followed to its end),
  and that an unresolved alias fails." — RESOLVED (G11 states both).
- skeptic-design-1.md #2, percentages: "List it by exact name, like the landing exception, and fail every other percentage." — RESOLVED (G11:
  "Percentages and bare numbers fail; the one that exists, `--panel-secondary-text-mix`, is listed by exact name").
- skeptic-design-1.md #2, cases: "Add both to the bad-CSS cases: a `var()` alias of a size token, and an unlisted percentage token." — RESOLVED (both in
  G11's list).
- skeptic-design-2.md #1, method: "Revise G12 to state how removed tests leave the sums. Either is enough: filter scratch copies of the reports by the exact
  list of removed titles (the same titles as `ledger.md`) before running `weights`; or add an opt-in option to `weights` that takes that list, with a
  selftest, leaving the rename rule as it is." — RESOLVED (G12 takes the first option; confirmed by the run above).
- skeptic-design-2.md #1, check: "the check that it worked (the total falls by the recorded seconds of the removed tests)" — RESOLVED (G12 "Check").
- skeptic-design-2.md #1, new titles: "what a file gets when all its titles are new (`hel1749`, perhaps `hel2103`)" — RESOLVED (G12: no row, 75th percentile).

### Criterion drift
Unchanged.

### Verdict: CONFIRM

### Non-blocking notes
- **G12.** Compare like with like: regenerate once unfiltered from the same runs and the "before" list, and measure the fall from that table, not from the
  checked-in one (it has 59 runs). Take both lists with `--reporter=json --project=dev`, the form `weights --list` reads. Expect a gap of a few seconds,
  because a median of sums is not a sum of medians.
- **G10.** The five-load test's comment points to `CreateCommandActions.test.tsx` for why the order was unstable. Name it in the ledger beside the display test.
- **G6.** The "MAXIMAL at 375 keeps both themes with HELIO_E2E_SLOW=1" case runs in no workflow (the weekly run takes only 390 and 768). Say so in the comment,
  so nobody assumes 375 dark is run weekly.
- **G6.** `ci.yml` near line 885 and `e2e/README.md` lines 291-296 describe the gate as MAXIMAL only; correct both with the other comments.
