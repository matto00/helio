# Leg-count sites (HEL-2087 tasks 1.1, 2.2)

Derived with `git grep -nE` on the worktree (a599a03f3), excluding `openspec/changes/archive/` and lockfiles.

| Site | Hit | Verdict |
| --- | --- | --- |
| `.github/workflows/ci.yml` e2e comment (~690) | history sentence + "backend 4 + e2e 8 = 12" | count: updated (12; 16 parallel jobs) |
| `.github/workflows/ci.yml` `max-parallel` | `8` | count: 12 |
| `.github/workflows/ci.yml` `matrix.shard` | `[1..8]` | count: `[1..12]` |
| `.github/workflows/ci.yml` (~925) | "one report per e2e shard leg (8 by default)" | count: updated |
| `.github/workflows/ci.yml` (682-687) | HEL-1698 (4 legs) / HEL-1772 (6 legs) history | not-a-count (history) |
| `.github/workflows/ci.yml` (233, 274, 281, 380) | jest/backend legs, backend 48-leg statistic | not-a-count (other jobs) |
| `scripts/e2e-shard/reports.mjs` | `DEFAULT_E2E_LEGS = 8` + comment | count: 12 + comment |
| `scripts/e2e-shard.mjs` | usage comment (`default DEFAULT_E2E_LEGS`) | not-a-count (no literal) |
| `scripts/e2e-shard-selftest/report-cases.mjs` | the guard (reads the constant) | not-a-count (the guard) |
| `playwright.config.ts` (187) | "the e2e matrix runs 8 legs" | count: updated |
| `e2e/README.md` (142, 144-148) | `plan` default, report count, `--legs` guidance, matrix count | count: updated (`--legs 8` added) |
| `MISTAKES.md` (211) | "HEL-1793 to 8 ... backend 4 + e2e 8 = 12" | count: updated; "~8 legs of a ~20-job pool" (HEL-1288) stays: history |
| `openspec/specs/e2e-ci-sharding/spec.md` (88) | requirement, no literal count | updated by the change delta |
| `.github/actions/e2e-setup/action.yml` | no count | not-a-count |

"The e2e job has 8 legs" does not exist in the live repo (`git grep` outside `openspec/changes/archive/` returns
nothing); it appears only in the archived `driver-constraints.md` files of HEL-1820/HEL-1791 and in the driver's lane
brief (C11). Reported to the orchestrator for the driver.

## Post-edit broad grep (task 2.2)

`git grep -nE '[^0-9]8 (legs|e2e)|e2e 8 |8-leg' -- . ':!openspec/changes/archive' ':!openspec/changes/restore-e2e-ci-headroom'`
returns one hit: `MISTAKES.md:211`, "backend + e2e shared ~8 legs of a ~20-job free-plan pool" (the HEL-1288 history
sentence, not a current count). Every other hit is gone.
