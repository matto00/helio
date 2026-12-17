## Skeptic Report — final gate (round 2, skeptic-final-2.md)

Commit reviewed `601fce77a4476872e53e88ff0e31ba6ad08470ce`. Base `22acce0707fd27c80b05e2d9e74e1e39c8c0baf9`, resolved live by `resolve-review-base.sh` (exit 0).

Spawn guard: `assert-cwd.sh` printed `FAIL cwd-mismatch`, because I inherited the HEL-1716 worktree as my working directory. The orchestrator
predicted this and told me to `cd` into WORKTREE_PATH explicitly. Every command ran in this worktree or in `.concertino/scratch/HEL-1566/`.
I read and wrote nothing in the HEL-1716 worktree. `assert-phase.sh servers` printed `PASS servers` for 6998/9905.

### What I verified (with evidence)

Commands I ran myself, each exiting 0:
- jest `features/panels`: 353 suites, 3659 tests passed.
- eslint `--max-warnings=0` on the changed wrap, label, test and e2e files.
- `npm run typecheck`.
- `npm run format:check`.
- The four HEL-1566 e2e specs (defaults, entrance, labels-edge, words): 19 of 19 passed.

I did not run the full frontend jest suite or the production build again.

I also built my own dashboards on the lane database: 8 bar charts, in light and dark, at 1440 (half-width) and at 390x844. I read the drawn labels
off the live ECharts instances and looked at every screenshot. I ran `categoryLabelWrap.ts` directly on 34 names at 5 to 9 characters a line.

| AC | Result | Evidence |
| -- | ------ | -------- |
| 1 legend | Met | Every single-series chart I built reports `legend false`. The defaults e2e covers the multi-series and stored-legend cases (passed). |
| 2 labels | Met | At half-width 1440, every label is drawn on all 8 of my charts, in both themes. No break is unmarked, and every tail has at least 3 letters. |
| 3 plot height | Met | The defaults e2e test "the plot grows with the panel height" passed in light and dark. |
| 4 reference label | Met | The labels-edge e2e "reference line at the axis maximum has its whole label inside the canvas" passed. The unit tests passed. |
| 5 snapshot | Met | The unchanged-path test passed. The last commit touches only the wrap module, its tests, the e2e and the docs (`git diff --stat 9e70c79ad 601fce77a`). |

#### Round-1 change requests

1. **Unmarked mid-word break: fixed.**
   - Every split now ends in `-`.
   - The tail has at least 3 letters and the head at least 2 (`categoryLabelWrap.ts:7-10`, `hyphenBreak`).
   - A run of digits is shortened with an ellipsis instead of hyphenated, and CJK text is never hyphenated.
   - 21 names with no split word are compared with strings captured from the old code.
   - Mutations 22 and 23 are recorded.
2. **Documentation option taken.** The spec delta (`specs/echarts-chart-panel/spec.md:58`) and design D3 now say that the split is decided on a
   conservative estimate, so a word that would just fit may still be split, with a hyphen. The comment on `ESTIMATE_BASE_UNDERSHOOT_PX` records the
   19.8 px measurement.
3. **Tests: done.** Unit lists cover industries, departments, weekdays and issue labels. `e2e/hel1566-chart-words.spec.ts` covers 1440 and 390 in
   both themes. `labelsFor` now rejects an unmarked break. The red run is in `red-e2e.txt`.

#### Visual judgment, as a user would see it

**Desktop, half-width at 1440 (AC2, and what the landing screenshots will show)**

This is clearly better than main. Main skips labels here: `before/light-bar8.png` draws 3 of 8. The branch draws every label:
- Weekdays: whole at 10 px.
- Months: whole.
- Browsers: whole.
- "Points for, by team": whole at 12 px.
- "Open issues by label": whole, including `enhancement`.
- Regions: wraps at spaces, for example `North/America`, and `Middle/East & Af…`.
- Industries and departments: hyphenated, for example `Technol-/ogy`, `Healthc-/are`, `Market-/ing`, `Recruit-/ing`.

Light and dark look the same. Nothing overlaps or is clipped, and the spacing is even.
Pictures: `A-dark-1440-page.png`, `A-light-1440-page.png`, `B-light-1440-page.png`.

**Phone, 390x844 (outside AC2, but the brief asked)**

Every label is drawn, marked, and readable without overlap:
- Industries: `Tech-/nolo…`, `Heal-/thca…`, `Fina-/nce`, `Ret-/ail`, `Manu-/fact…`, `Auto-/moti…`, `Gove-/rnme…`.
- Weekdays: `Mon-/day` … `Sun-/day`.

Each fragment can still be decoded, and the tooltip carries the full name.

- **`Fina-nce` and `Ret-ail`.** These follow the usual 2-before, 3-after hyphenation minimum. They are legible, though they do not break at a
  syllable.
- **`Tech-/nolo…` (a word that needs a third line).** This is the weakest case. With the hyphen, a 10-letter word no longer fits in two lines of
  5 characters. Round 1's unmarked `Techn/ology` showed the whole word. The trade is the one round 1 asked for: a hyphen or an ellipsis, never an
  unmarked break.

**Comparison with main at 390 (inferred, not measured).** I did not render main at 390: that would need a second server pair. Main uses ECharts'
automatic thinning there. `before/light-long8.png` shows that main draws 2 of 8 long labels on a wider plot. At 390, main would show about every
second or third name whole and leave the other bars unlabelled. I judge the branch's all-labels-marked rendering about equal to main in polish and
better in information. I found no chart that reads clearly worse than main.

Pictures for 390: `light-390-Industries.png`, `dark-390-Industries.png`, `dark-390-Departments.png`, `light-390-Weekdays.png`,
`light-390-Regions.png`, `dark-390-Openissuesbylabel.png`.

All pictures are persisted under
`/home/matt/Development/helio/.concertino/runs/HEL-1566/evidence/.concertino/scratch/HEL-1566/skeptic-final-2/`.

**Page errors:** only the 401 from `/api/auth/me` before login, and the `localStorage` SecurityError that the test's own page isolation causes.
Neither comes from this change.

### Verdict: CONFIRM

### Non-blocking notes

- **For HEL-1591 / the owner (changes product behaviour if acted on).** The conservative width estimate splits words that would fit on the real
  plot:
  - At 390, "Open issues by label" draws `enhancem-/ent` in a 74 px slot that would hold the whole word at 10 px.
  - At 390, `Mon-/day`, `Fri-/day`, `Ret-/ail` and `Ocea-/nia` are split although the real 37.6 to 44.5 px slots hold 6 to 7 characters. The
    canvas's 32 px width step (336 is read as 320) and the forced 5-character minimum together undershoot by 1 or 2 characters.
  - At 1440, `Technol-/ogy`, `Automot-/ive` and `Governm-/ent` are split in a 60 px usable slot that holds 10 characters at 10 px.

  This is the documented trade-off (spec line 58, design D3), accepted in round 1. If the landing's phone screenshots should show `enhancement`
  whole, the cheapest lever is to fit at the largest count the estimate plus its bound allows, with `hideOverlap` kept as the safety net. That is a
  follow-up, not this PR.
- **Behaviour, pre-existing mechanism.** At 390, "Open issues by label" labels its value axis `50 / 20 / 0`, which is uneven: HEL-1444's split cap
  plus `showMaxLabel`. The second label line takes one row of the cap (`splitCapWithExtras`). This is minor, and the 1-line charts are not
  affected.
- **Test environment, not this diff.** A scratch dashboard of 8 Output charts at once never got past the data skeleton within 25 s. Every panel
  stayed in its loading state with no canvas. With 4 charts it loads in about 2 s. This diff is frontend chart-option code only and does not touch
  data loading. It may be a pipeline-run concurrency limit on the lane backend. I did not investigate further.
- **Evidence overwritten.** Running the e2e specs rewrote the executor's `evidence/after/words-*.png` (same commit, fresh renders).
