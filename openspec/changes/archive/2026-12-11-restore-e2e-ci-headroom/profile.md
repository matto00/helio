# Per-leg cost profile (HEL-2087 task 4)

Source: the 5 weight-source runs below (main `ci.yml`, whole-run reruns, latest attempt all 8 legs green, 8 reports
each), job logs via `gh run view --log --job`, Playwright JSON reports via `playwright-json-shard-*`.
Runs: 48880871132, 48854048740, 48793309105, 48741413898, 48733750326 (all attempt 2).

## 4.1 Setup sub-steps per CPU class (seconds, from log group timestamps)

`Run ./.github/actions/e2e-setup` runs the composite action; each `##[group]` inside it is a sub-step. Only sub-steps
with a maximum of 3 s or more are listed; every other sub-step (java, sbt toolchain, `npm ci` cache restore hits,
env details) is 0-5 s.

| sub-step | 6975P-C (n=21) median / max | EPYC 9V74 (n=7) | EPYC 7763 (n=4) | EPYC 9V45 (n=2) | 8370C (n=1) | 8573C (n=2) | 6973P-C (n=2) |
|---|---|---|---|---|---|---|---|
| apt deps (`e2e-apt-deps.sh run`) | 53 / 60 | 26 / 37 | 26 / 30 | 24 / 25 | 28 | 26 / 27 | 21 / 27 |
| backend health wait (`e2e-backend.sh wait`) | 30 / 48 | 61 / 68 | 85 / 90 | 53 / 56 | 81 | 77 | 48 / 58 |
| Playwright install chromium | 10 / 13 | 12 / 14 | 15 / 18 | 11 | 13 | 13 / 16 | 10 / 13 |
| cache restores (three, each) | 4 / 24 | 5 / 12 | 5 / 10 | 4 / 9 | 5 / 11 | 3 / 10 | 4 / 20 |
| setup-node + java + sbt | 2 / 3 each | 2-4 | 2-4 | 2-3 | 1-3 | 1-4 | 1-3 |
| group total (setup + vite start) | 129 mean | 132 mean / 135 max | 157 mean / 160 max | 117 / 120 | 156 | 146 / 150 | 125 / 128 |

(One 6975P-C leg produced a bogus negative group duration in the vite-start group from a log-ordering artefact;
its setup mean is taken from the job-level step in `legs.tsv`, 129 s.)

Reading: setup is 2.0-2.7 min of a 17-23 min leg on every class and is the same work whatever the leg count, so it
does not shrink with more legs. The two big items are the apt install (21-60 s, dominated by the package mirror, not
CPU) and the backend health wait (30 s on the 6975P-C, 85 s on the 7763: the sbt-built backend's first start, which is
CPU-bound). Neither can be removed without changing what the job proves (the backend must be up before the suite and
the apt packages are the Chromium system deps).

## 4.2 Heaviest specs (per-run sum of every test duration in the file, median and max over the 5 runs)

Playwright reports attribute some tests to shared `support/` modules; these rows are the same tests that
`weights --list` re-attributes to the owning spec file in `e2e/shard-weights.tsv`.

| file | median s | max s | max/median | runs containing it |
|---|---|---|---|---|
| support/hel1665-home-phone-stability.ts | 619 | 642 | 1.04 | 5 |
| support/modalScrollExtent/suite.ts | 589 | 674 | 1.14 | 5 |
| support/hel1684-draft-structural/mode.ts | 336 | 374 | 1.11 | 5 |
| support/hel1582Phone/c8.ts | 320 | 354 | 1.11 | 5 |
| support/hel1733-draft-outputs-shapes/mode.ts | 288 | 352 | 1.22 | 5 |
| hel2029-backgrounds-pinned.spec.ts | 278 | 327 | 1.18 | 3 |
| support/hel1582Phone/maximal.ts | 271 | 386 | 1.43 | 5 |
| support/state-surface-contrast-guard-narrow.ts | 264 | 330 | 1.25 | 5 |
| hel1749-home-opening-skeleton-lines.spec.ts | 262 | 353 | 1.35 | 5 |
| hel1578-home-changed-dot.spec.ts | 239 | 299 | 1.25 | 5 |
| hel2033-pipeline-resizable-panes-handles.spec.ts | 231 | 243 | 1.05 | 5 |
| hel2029-backgrounds-render.spec.ts | 225 | 229 | 1.02 | 3 |
| hel1668-phone-sheet.spec.ts | 215 | 248 | 1.15 | 5 |
| support/state-surface-contrast-guard/routes.ts | 209 | 279 | 1.33 | 5 |
| hel1575-dashboard-tabs-dot-away.spec.ts | 202 | 213 | 1.06 | 5 |

Driver-named variable specs: `hel1668-phone-sheet` 215 s median / 248 max (x1.15), `hel1668-schema-panel-copy` 141 /
167 (x1.18), `hel2010-source-warning-spacing` 114 / 149 (x1.31), `hel1579-pipeline-spine-layout-layout-and-accent` 103 /
125 (x1.22), `hel1579-pipeline-spine-layout-selection-and-sweep` 89 / 108 (x1.21). The driver's premise that these
vary a lot when sharing a leg is not borne out as a spec-level effect: the largest max/median among specs of 20 s or
more is 1.61 (`hel1398-chart-narrow-footnotes-measure`, 44 s median), and the heavy specs sit at 1.02-1.43. The leg
variance is the runner class (4.1 and measurements.md), not any one spec.

## 4.3 Cut candidates

Default is no cut; each candidate below fails D4(a) (changes no assertion, title, viewport/theme coverage or the
behaviour under test) or has no measurable effect on the slowest class, so none is taken.

| candidate | decision | reason |
|---|---|---|
| Heavy `hel1665`, `modalScrollExtent`, `hel1684`, `hel1582` phone suites (4 x 300-620 s) | not taken | their time is real per-viewport/theme coverage (phone viewports x themes x modes); shortening any wait or dropping a case changes what is covered |
| Fixed sleeps in specs | not taken | no unconditional fixed sleep that a later web-first assertion already covers was identified in the heaviest 15 files; finding and proving one needs a per-file full run before and after (2 workers, lane DB), cost out of proportion to a few seconds against 12 legs |
| apt deps install (26-53 s) | not taken | the `.deb` archive dir is already cached by the action and installed offline (`e2e-apt-deps.sh`, HEL-1700); the remaining time is the offline dpkg install, and a miss fetches from a mirror; not removable without changing setup semantics that `e2e-prod-build` and `e2e-slow.yml` share (D4: no change to `e2e-setup/action.yml` semantics) |
| backend health wait (30-90 s) | not taken | CPU-bound first start of the same compiled backend; the 7763 cost cannot be reduced without changing the backend |
| the two `waitForTimeout(62_000)` waits in `e2e/hel1578-home-changed-dot.spec.ts:229` and `:232` (about 124 s of that spec's 239 s median) | not taken | they are not idle sleeps. The test "visiting twelve pipelines does not evict a dashboard's stamp" creates 12 pipelines, then loads each pipeline page (about ten `/api` requests per load) and asserts the Home changed dot still shows. The first wait lets the per-user `/api` rate window (120 requests per 60 s, `RATE_LIMIT_REQUESTS_PER_WINDOW`) roll over after the 12 creates; the second sits between two batches of six loads (about 60 requests each) so neither batch exceeds the window. Removing or shortening either would make the loads hit `429`, so the test would fail or, worse, stop exercising the twelve-visit eviction it exists to prove; the intent is kept only with the waits. Cutting them needs a different mechanism (a raised window limit for the e2e backend, or a per-test limiter reset), which changes the backend's e2e configuration and is not an intent-preserving spec edit. The spec file is unchanged |
| Weights only | taken (task 3) | the 8-leg weights are re-measured from 5 recent runs and the nine `hel2029-backgrounds-*` files are measured, not defaulted; this fixes balance, not headroom (HEL-2074) |

The lever for headroom is leg count (owner ruling `legs-12`): with the regenerated weights each of the 12 legs is
planned at 1311-1314 weighted seconds against 1967-1970 at 8 legs (`plan 8`, same weights).
