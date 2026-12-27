# Places that stated the e2e leg count

The one source is `jobs.e2e.strategy.matrix.shard` in `.github/workflows/ci.yml`.

| Place | Before | Now |
| --- | --- | --- |
| `scripts/e2e-shard/reports.mjs` `DEFAULT_E2E_LEGS`, `EXPECTED_SHARD_REPORTS` | literal 14 and owner-ruling history | `defaultE2eLegs()` reads the matrix |
| `scripts/e2e-shard.mjs` `plan` default and usage comment | `DEFAULT_E2E_LEGS` | `defaultE2eLegs()` |
| `ci.yml` `e2e` job, `max-parallel` | literal | stays; the selftest fails when it differs from the list |
| `ci.yml` `e2e` job, `strategy` comment | history ending at 14, "selftest asserts its default leg count" | history stays (the block that owns it); last sentence names the list as the source |
| `ci.yml` `e2e-prod-build` job, report upload comment | "14 by default since HEL-2093" | number removed |
| `e2e/README.md` (`plan` default) | "default 14 legs since HEL-2093" | points to the matrix |
| `e2e/README.md` (acceptance bar) | report counts per era and `--legs` values | "pass `--legs <n>`", no number |
| `e2e/README.md` (workers paragraph) | "runs 14 legs ..." with history | points to the `strategy` block |
| `playwright.config.ts` comment on `workers` | "runs 14 legs" with history | points to the matrix |
| `MISTAKES.md` backend-matrix paragraph | history and "backend 5 + e2e 14 = 19" | points to the `strategy` block; line count unchanged |

Left as they are: `openspec/specs/e2e-ci-sharding` (the requirement states the number and ruling; changed by this
change's delta), dated delivery notes, and archived change documents. `scripts/e2e-backend.sh` names "e2e legs 2, 12,
14" of a past incident, which is not a leg count.

## Backend leg count (six legs)

The one source is `jobs.backend.strategy.matrix.shard` in `.github/workflows/ci.yml`; the shard count passed to the
build is `strategy.job-total`.

| Place | Before | Now |
| --- | --- | --- |
| `ci.yml` `backend` job, `max-parallel` and the last-leg condition | 5 and `matrix.shard == 4` | 6 and `== 5`; `check-ci-backend-selftest-leg.mjs` fails when either does not follow the list |
| `ci.yml` `backend` job, comment above `max-parallel` | "Five legs" and per-leg figures | the owner decision, the measured reason and the total of 23 |
| `ci.yml` comment above the diagnostics selftest step | repeated the list and the leg number | points to the guard |
| `ci.yml` `e2e` job, `strategy` comment | "backend 5 + e2e 17 = 22" | "with the backend job's legs that makes 23" |
| `check-ci-backend-selftest-leg.selftest.mjs` | literal list, 5 and 4 | numbers taken from the workflow |
| `MISTAKES.md` | "a 5-leg matrix" and "~1/5 of the suites" | points to the matrix; line count unchanged |

Left as they are: dated measurements in `ci.yml` comments that describe earlier layouts ("four legs", "no fifth shard
(added later)").

## Search used (e2e count)

```
$ git grep -n -i -E '(\b14\b.{0,30}\b(legs?|shards?)\b)|(\b(legs?|shards?)\b.{0,30}\b14\b)|e2e 14|14 by default|14 since' -- . ':!openspec/changes' ':!openspec/specs' ':!*.tsv' ':!*.sql'    # after the edits
.github/workflows/ci.yml:819:    # profile.md). HEL-1698 owner ruling (2026-10-22) knowingly superseded that with 6 legs, the HEL-1772 owner ruling (2026-11-18) with 7 and the HEL-1793 owner ruling (2
backend/src/test/scala/com/helio/api/protocols/pipelines/PipelineStepSecondSourceGuardSpec.scala:69:          // ALSO None -- guarding BOTH legs independently (task 11.14/11.11's "break each leg
scripts/e2e-backend.sh:79:    # emitting ObjectFormat.scala (CI e2e legs 2, 12, 14). `run` itself is forked, so this heap is the compile's alone. 2 GiB doubles
```
