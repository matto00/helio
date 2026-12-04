## Standing Constraints

- [C1] Read `openspec/changes/split-small-features-landing-css/driver-brief.md` before starting; every constraint in it
  binds (no .env reads incl. `.concertino.env`, quoted heredocs, separate Write/Edit calls, no pkill/pgrep, jest 3 /
  Playwright 2 workers total + nice -n 19, Bash timeout 600000, scratch only in the main checkout's
  `.concertino/scratch/HEL-1969/`, no repo tree copies, lane DB `helio_hel1969` exported in the same command for any
  server/Playwright/DB run, no deploy/release/sync, no session link, never the file-length cleanup epic's id anywhere,
  commit prefix `HEL-1969`).
- [C2] Structure only for the 12 files: code and tests move verbatim (design D2-D4). A bug found while splitting, or a
  cross-describe leak in one of the 9 split test files, is reported to the orchestrator for follow-up triage, never
  fixed inline. The ONLY added setup in this change is design D5's per-describe isolation in the PipelineDetailPage
  parts (owner ruling).
- [C3] Base evidence (design D6) and D5's red runs are captured and committed BEFORE any source or test edit.
- [C4] Stylesheet readers per design D3 (R1 repoint with red proof, R2 walks unchanged with identical output and a red
  proof, R3 recorded only; no resolver in any file that does not read a stylesheet by path). Name-pinned lists and
  path-keyed inclusions/exclusions re-pinned with proof red; a guard is never blinded.
- [C5] Production importers keep importing from the original paths; no production `.tsx`/component/hook change.
- [C6] Test files follow D4 + D4a (owner ruling "shared helpers, mock calls stay").
- [C7] D5 fixes copy setup verbatim from the describe it leaked from, per describe; no title/body/assertion change.

## 1. Base evidence

- [x] 1.1 `cd frontend && nice -n 19 npm ci` (and root `npm ci` if root `node_modules` is missing or stale); createdb
      `helio_hel1969`.
- [x] 1.2 Line counts -> `evidence/line-counts-before.txt`.
- [x] 1.3 Full frontend jest `--ci --json` at base (D6a) -> `evidence/jest-titles-base.txt`; base fully green.
- [x] 1.4 `settingsSlice` export surface + runtime probe (D6c/e), `npm run build` hash-stripped CSS + asset list (D6f),
      R2 walk base outputs (D3).
- [x] 1.5 Name-pin search for all 12 files (D7) -> `evidence/name-pins.txt`; per-file leakage + header classification
      for the 9 test files (D4) -> `evidence/serial-check.txt`; e2e selection (D6h) -> `evidence/e2e-selection.txt`.
- [x] 1.6 D5 red: each PipelineDetailPage part alone, each top-level describe alone (exact selection, D5), reverse file order + within-file `--randomize` with 3 seeds ->
      `evidence/pdp-isolation-red.txt`.
- [x] 1.7 Base screenshots (D6g) with the base `frontend/src` checked out in the worktree, then restore and prove it
      equals HEAD; stop the servers.
- [x] 1.8 Commit the base evidence.

## 2. PipelineDetailPage isolation (design D5)

- [x] 2.1 Add per-describe setup, copied verbatim from the describe each leaked from; `pdp-isolation-allowed-diffs.txt`.
      Any part that would exceed 400 lines is split by top-level describe per D4/D4a (D5 line budget), names checked
      free, titles kept.
- [x] 2.2 Re-run 1.6's three modes green with exact selection (selected == expected per describe, from `--json`);
      mutation red (committed `.txt`); idempotence check; parity vs base; line counts of every touched part <= 400;
      commit. An intra-describe order dependence stops the work and goes to the orchestrator.

## 3. `settingsSlice.ts` (design D2)

- [x] 3.1 Move state types/initial state and thunks into siblings; facade re-exports everything; slice stays.
- [x] 3.2 Export surface, runtime identity, source parity, service-mock red arm; gates; commit.

## 4. Stylesheets (design D3)

- [x] 4.1 Split `HomePage.css` and `landing.css` into ordered parts behind import-only entries.
- [x] 4.2 Reader inventory: R1 repoints (each red once), R2 walks identical (red once per kind), R3 recorded; re-pins
      with red proofs; declared per-file guard title changes.
- [x] 4.3 Concatenation check, parser parity (red once), built-CSS + asset-list compare; gates; commit.

## 5. Test files (design D4/D4a)

- [x] 5.1 Confirm each new `features/<f>/test/` folder is tolerated by every walking guard; mock-delegation probe on
      the first file -> `evidence/guards-and-css-extras.txt`, `evidence/pin-red-mock-delegation.txt`.
- [x] 5.2 Split the 9 test files in batches, committing after each with an updated `evidence/split-map.txt`; helpers
      not collected; every part and helper at or under 400.
- [x] 5.3 Mock-identity probe and the three mock-delegation red arms.
- [x] 5.4 Declaration-level parity (D6b) green on all 9, red on its arms.

## 6. Final evidence

- [x] 6.1 Full jest `--ci --json` at head; title compare (D6a) -> `evidence/jest-titles-compare.txt`.
- [x] 6.2 Full gate set (D6d) green; no production `.tsx` changed (D6e3/e4 check).
- [x] 6.3 Head screenshots and pixel compare against base, both themes, desktop and 390x844 (D6g) ->
      `evidence/visual-notes.txt`.
- [x] 6.4 Selected e2e specs (D6h), Playwright 2 workers, lane DB; failures compared by title with C11.
- [x] 6.5 `evidence/line-counts-after.txt`; no in-scope file over 400; every new file and every D5-touched
      PipelineDetailPage part at or under 400; before/after
      table -> `evidence/pr-table.txt`; close-out list (D8) -> `evidence/closeout.txt`.
- [x] 6.6 `files-modified.md` as a plain full-path list. Stop every server you started (stop-servers.sh, exact PIDs);
      remove any detached scratch worktree; no background watcher left running.
