## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed at HEAD 6c2a8d73f3579ed4ac456217ebba6676525a877a; the change directory is untracked. No browser test was run.

### What I verified (with evidence)
- **G2.** Read `hel2103`, its support file, all of `hel2083-image-*`, and `hel2029` render, scrolled and pinned. The revision uploads one image per
  image cell and proves the two differ. The kept-at-390 rule fits the files; `hel2083-image-plates` phone plates exist only at 390 and stay.
- **G3.** `measure.ts:130` and `suite.ts:94` match the design's index remark. Popover tests are light only and stay.
- **G4, G5.** Read the matrix, the summary-first file and `hel1749`. The present sentence is one line from 431 px. The font-swap tests in the dark
  file are not dark copies; the design now says so. G5 now resets the emulated OS setting before `off`.
- **G8.** `tabsBrowserTriggers.ts`: 30 s gap, starting at 0 per page load, so the wait must be per page, as revised. `rateWindowReset.ts` clears only
  the general limiter, as revised.
- **G11.** My own PostCSS parse again finds 36 theme rules. Every custom property in them is a colour, image, shadow, one of three alias kinds, or
  `--panel-secondary-text-mix`. The revised rules accept the tree. PostCSS is present only transitively in `frontend/node_modules`; the design covers that.
- **R5.** `hel1028` is now marked "data loss"; the access rows keep every access assertion.
- **G12.** Ran the real `scripts/e2e-shard/attribute.mjs` on the recorded run 52137452251 (14 reports, 2,056 tests) with a test list from which I had
  taken 171 of the planned removals (2,043 s). Before: 27,585 s. Regenerated with the list: 27,585 s. Dropped: 0. See change request 1.

### Stated selection criterion
"A test keeps both themes if any assertion reads a colour, contrast, luminance or painted pixel, or a style that the theme rules above set."
"One theme: light. Four combinations (theme x size) become two: light at 1280, dark at the phone size."
"If no remaining test turns red, restore a copy."

### Prior change requests
- skeptic-design-1.md #1, one upload: "upload one image per image cell" — RESOLVED (design.md G2: "upload one image per image cell").
- skeptic-design-1.md #1, red run: "record a fault run in which the white cell itself goes red (its failure message names the cell)" — RESOLVED
  (G2: "the plate removed with only the white cell run, so that cell itself is seen red").
- skeptic-design-1.md #1, different images: "prove that the two cells used different images, for example different upload ids or a sampled canvas
  pixel" — RESOLVED (G2: "the two upload ids differ and the painted canvas beside the banner is dark or light accordingly", plus a same-image fault run).
- skeptic-design-1.md #2, aliases: "State that an alias passes only when the token it points to is itself a colour, image or shadow (followed to its
  end), and that an unresolved alias fails." — RESOLVED (G11 says both).
- skeptic-design-1.md #2, percentages: "List it by exact name, like the landing exception, and fail every other percentage." — RESOLVED (G11:
  "Percentages and bare numbers fail; the one that exists, `--panel-secondary-text-mix`, is listed by exact name").
- skeptic-design-1.md #2, cases: "Add both to the bad-CSS cases: a `var()` alias of a size token, and an unlisted percentage token." — RESOLVED (both are
  in G11's list of cases).

### Criterion drift
Unchanged.

### Verdict: REFUTE

One required revision, confined to G12. It loses no check and does not block groups G1 to G11.

### Change Requests
1. **G12 and R3: the regenerated weight table would still count every removed test.** `attributeFile` in `scripts/e2e-shard/attribute.mjs` ends with
   `current.files.has(reportedFile) ? reportedFile : null`: a result whose title no longer exists stays on its file if the file still exists. That is
   intended for renamed tests, and a selftest fixes it ("a renamed test in a still-discovered file stays on the reported file"). Only tests of deleted
   files are dropped. The planned command therefore leaves almost all the old weights:

   | File | Table now | Regenerated as planned | Correct after the cut |
   |---|---|---|---|
   | hel2078-desktop-unchanged | 180 | 180 | 89 |
   | hel1759-popover-keyboard-focus | 142 | 142 | 71 |
   | hel2083-image-tinted-rows | 213 | 213 | 62 |
   | hel1665 dark, summary first | 234 | 234 | 64 |

   (Seconds, from that one run.) So the proposal's "regenerated for the smaller suite" would not happen, and G12's statement of which files stay too high
   ("files whose tests changed length (G2, G4, G5, G8)") is wrong: every reduced file does. The groups would be balanced on false weights.
   Revise G12 to state how removed tests leave the sums. Either is enough:
   - filter scratch copies of the reports by the exact list of removed titles (the same titles as `ledger.md`) before running `weights`; or
   - add an opt-in option to `weights` that takes that list, with a selftest, leaving the rename rule as it is.

   Also state: the check that it worked (the total falls by the recorded seconds of the removed tests), and what a file gets when all its titles are new
   (`hel1749`, perhaps `hel2103`): with no row it takes the 75th percentile; with the old rows it keeps the full old time.

### Non-blocking notes
- **G2.** Removing the plate can turn the white cell red only in dark. In light, white differs from the theme base by about 14 levels plus the wash, and
  the allowance is 45. The black cell is the mirror case. Record the dark run and say so.
- **G2.** Still worth making one kept 390 cell of `hel2029-backgrounds-render` a flat, scrimmed one: only flat cases check the modelled pixel.
- **G4.** Two single-line controls remain in the band where the placeholder rule applies (620 px and up). If the planted fault for that rule is not red at 620,
  R4 requires a width to come back.
- **G11.** Tell a shadow from a border: `2px solid var(--app-accent)` holds a length and a colour and is a size. Add it to the bad cases.
- **G12.** The table's header names 59 runs; the local folder has 57 of them. 51988566645 and 52170120636 are missing. Download them or say the set changed.
- **README.** `e2e/README.md:159` says a deleted test "is dropped and named"; that is true only when its file is gone too.
