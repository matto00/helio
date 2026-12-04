## Standing Constraints

- [C1] Read `openspec/changes/split-shared-app-theme-files/driver-brief.md` before starting; every constraint in it
  binds (no .env reads incl. `.concertino.env`, quoted heredocs, separate Write/Edit calls, no pkill/pgrep, jest 3 /
  Playwright 2 workers total + nice -n 19, Bash timeout 600000, scratch only in the main checkout's
  `.concertino/scratch/HEL-1968/`, no repo tree copies, lane DB `helio_hel1968` exported in the same command for any
  server/Playwright/DB run, no deploy/release/sync, no session link, never the parent epic's id anywhere, commit prefix
  `HEL-1968`).
- [C2] Structure only: code and tests move verbatim (design D2-D4). A bug found while splitting, or a test file that
  depends on cross-describe leakage, is reported to the orchestrator for follow-up triage, never fixed inline.
- [C3] Base evidence (design D6) is captured and committed BEFORE any source edit. This replaces red-first.
- [C4] Stylesheet readers per design D3: R1 jest text readers repointed to `readCssWithImports` with a red proof; R2
  walks (e.g. `scripts/check-tokens.mjs`) unchanged, with identical base/head output and a red proof; R3
  comment/label-only hits recorded with no code change; NO resolver or code change in any file that does not read a
  stylesheet by path. Name-pinned lists and path-keyed inclusions/exclusions are re-pinned with proof red (D3/D5); a
  guard is never blinded. If a split cannot satisfy a guard, stop and escalate.
- [C5] Production importers keep importing from the original paths; components stay defined in their original files
  and are split only by D2's K1/K2/K3 extractions; no K3 element with a render-time side effect.
- [C6] Test files follow D4 + D4a (owner ruling "shared helpers, mock calls stay").
- [C7] Every split component is proven under StrictMode (D6e4); MobileNavSheet's interlock is kept contiguous and
  proven (D2 ruling, D6e4iii).
- [C8] In a test file being split, `readFileSync(<same path>)` -> `readCssWithImports(<same path>)` (plus its import
  line) is the ONLY permitted body edit: counted in `allowed-diffs.txt`, applied in the stylesheet commit before the
  test split, and D6(b) for those files runs against that commit with `evidence/r1-substitutions.txt` showing the
  commit's diff is exactly the counted substitutions (design D3 collision rule).

## 1. Base evidence

- [x] 1.1 `cd frontend && nice -n 19 npm ci` (and root `npm ci` if root `node_modules` is missing or stale).
- [x] 1.2 Line counts -> `evidence/line-counts-before.txt`.
- [x] 1.3 Full frontend jest `--ci --json` at base (D6a) -> `evidence/jest-titles-base.txt`; base fully green.
- [x] 1.4 Export surfaces (D6c), runtime probe (D6e), DOM capture twice at base (D6e3), StrictMode DOM capture twice at
      base (D6e4i), `npm run build` hash-stripped CSS + asset list (D6f), base output of the R2 walk `scripts/check-tokens.mjs`
      (D3).
- [x] 1.5 Name-pin search for all 20 files (D5) -> `evidence/name-pins.txt`; shared-state, leakage and header
      classification per test file (D4) -> `evidence/serial-check.txt`; MobileNavSheet interlock map ->
      `evidence/mobilenav-interlock.txt`; e2e selection by body + support helpers (D6h) -> `evidence/e2e-selection.txt`.
- [x] 1.6 Base screenshots (D6g) with the scratch Playwright script against servers started from this worktree at base
      (lane DB), then stop the servers.
- [x] 1.7 Commit the base evidence.

## 2. Source modules (design D2)

- [x] 2.1 Pure-function and data class: `appearance.ts`, `sessionModuleStateAllowlist.ts` (red proof on the guard).
- [x] 2.2 Component class (K1/K2/K3 only): `App.tsx`, `SidebarItemList.tsx`, `MobileNavSheet.tsx` (HEL-787 ruling),
      `DataGrid.tsx`.
- [x] 2.3 StrictMode audit + MobileNavSheet StrictMode guard test (green at base and head, red on the scratch
      mutation, red run committed as `.txt`) (D6e4).
- [x] 2.4 Export-surface, runtime probe, source parity + hook sequences + `allowed-diffs.txt` (D6c/e/e2); DOM capture
      compare with its red arm (D6e3); StrictMode DOM compare (D6e4i); gates; commit.

## 3. Stylesheets (design D3)

- [x] 3.1 Split `theme.css`, `App.css`, `DataGrid.css` into ordered parts behind import-only entries.
- [x] 3.2 Reader inventory per D3: R1 jest text readers repointed to `readCssWithImports` (including the 12 sites in
      the three still-unsplit test files, C8), R2 walks recorded with identical base/head output, R3 comment/label-only
      hits recorded with no code change; one red proof per R1 reader and per walk; `accentTextSourceSyncGuard`'s
      `theme.css` exclusion and any other path-keyed inclusion/exclusion re-pinned with a red proof; guard partition
      and exception/baseline re-pins with red proofs; declared per-file guard title changes;
      `evidence/r1-substitutions.txt`.
- [x] 3.3 Concatenation check, parser parity (red once), built-CSS + asset-list compare (D6f); gates; commit.

## 4. Test files (design D4/D4a)

- [x] 4.1 Confirm `shared/test/`, `app/test/`, `theme/test/` are tolerated by every walking guard; mock-delegation probe
      on the first file -> `evidence/mock-delegation-probe.txt`.
- [x] 4.2 Split the 11 test files in batches (theme guards; shared; app), committing after each batch with an updated
      `evidence/split-map.txt`; helpers not collected (`jest --listTests`); every part and helper at or under 400.
- [x] 4.3 Mock-identity probe and the three mock-delegation red arms.
- [x] 4.4 Declaration-level parity (D6b) green on all 11, red on arms 1-5 and 6i-6iii.

## 5. Citations (design D5)

- [x] 5.1 Repoint `DESIGN.md:1988`, `DESIGN.md:1990`, `e2e/hel1003-actions-menu-keyboard-reach.spec.ts:141`,
      `docs/contrast-audit.md:212` at the rule each means -> `evidence/citations.txt`; commit.

## 6. Final evidence

- [x] 6.1 Full jest `--ci --json` at head; title compare (D6a) -> `evidence/jest-titles-compare.txt`.
- [x] 6.2 Full gate set (D6d) green.
- [x] 6.3 Head screenshots and pixel compare against base, both themes, desktop and 390x844 (D6g) ->
      `evidence/visual-notes.txt`.
- [x] 6.4 Selected e2e specs (D6h), Playwright 2 workers, lane DB; failures compared by title with C11.
- [x] 6.5 `evidence/line-counts-after.txt`; no in-scope file over 400; every new file at or under 400; before/after
      table -> `evidence/pr-table.txt`.
- [x] 6.6 Stop every server you started (stop-servers.sh, exact PIDs); remove any detached scratch worktree; no
      background watcher left running.
