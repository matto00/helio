## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed: `task/remove-notes-folder/HEL-2231` at `290961ec5ec7ea256944f56f8583aaa6ada45adc` against base
`a7a4c4c5db8233c2c3d0b123c5c6ecf3a57c2fe6` (resolved live with `resolve-review-base.sh`). The diff review began at
`7f48ce94f`. `290961ec5` was committed during the review and changes only one line of
`evidence/green-gate.txt`, the scanned-file count. No code changed between the two commits, so the gate runs on
`7f48ce94f` below cover the code at `290961ec5`.

### Phase 1: Spec Review — PASS
Issues: none.

- Done-when, re-derived independently:
  - `ls notes` fails and `git ls-files notes/` returns 0 files. `git diff -M --summary` records
    `rename {notes => docs}/mobile-pwa-handoff.md (100%)`, a pure move.
  - **Live `notes/` citations.** This grep excludes `openspec/changes/archive`, `docs/superpowers` and this change's
    own directory: `git grep -n "notes/"`. It returns only:
    - `ProposalReview.test.tsx:190` and `scripts/release/backfill-tags.sh:35,53`. The driver ruled these unrelated
      strings.
    - `scripts/check-no-credential-in-agent-surface.mjs:92`. This is a history comment that records HEL-2231's
      removal of the surface. It is not a path citation.
  - **`mobile-pwa-handoff` citations.** With the same exclusions, every hit is `docs/mobile-pwa-handoff.md` except
    `docs/README.md:12`. That line is a bare name inside `docs/`'s own README, so it is correct.
  - **Deleted files.** No live file cites any of the other 7 deleted basenames: the `git grep` for each name
    returned exit code 1 (no match).
  - **`git grep -w notes` over the gate and selftest files.** Only history wording remains: gate header lines 91-92
    and `paths.mjs:67`. `three` appears only at unrelated sites: entry lines 27, 112, 185, 188 and 201,
    `run.mjs:81` and `paths.mjs:16`.
  - The gate and selftest are green, and a planted key under `docs/` is caught. Details are in Phase 2.
- No acceptance criterion is reinterpreted. Every task is ticked and matches the diff.
- **Scope.** The diff is comment-only in `frontend/` and `e2e/`. Outside those, it changes the gate and selftest,
  `.gitignore:98`, `.dockerignore`, `CLAUDE.md` (the two-line pointer only), `docs/README.md` (one clause) and
  `CONTRIBUTING.md`.
- **`CONTRIBUTING.md`.** It is 410 lines at the base and at HEAD (`numstat 3 3`). The only hunks are the
  credential-gate sentences at :186 and :205-206. The Feature flags section is untouched.
- **Spec delta.** `agent-surface-credential-gate` MODIFIES "Declared scan surfaces". The MCP and coverage scenarios
  are kept verbatim. The delta drops notes from the delivery-evidence scenario and adds two scenarios: "notes is not
  a surface" and "planted key in docs fails". `npm run check:openspec` and `check:spec-structure` both pass.
- `CONSTRAINTS: []` in `workflow-state.md`, so no standing constraint applies.

### Phase 2: Code Review — PASS
Issues: none blocking.

My own gate runs:
- **Credential gate, clean detached worktree at `7f48ce94f`:** exit 0. The output is `OK (21704 files … 24 docs,
  0 violations)` and names no notes surface. Evidence:
  `/home/matt/Development/helio/.concertino/runs/HEL-2231/evidence/.concertino/scratch/HEL-2231/eval-1/gate-clean.txt`.
- **Selftest, same clean worktree:** exit 0, `OK`, 93 `ok` lines. The `docs/` vendor-plant case passes: the planted
  key fails the gate, and the failure names the file but never the value. Evidence:
  `/home/matt/Development/helio/.concertino/runs/HEL-2231/evidence/.concertino/scratch/HEL-2231/eval-1/selftest-clean.txt`.
- **Selftest in the delivery worktree:** this first run failed 16 cases. A second selftest was running in that same
  worktree at the same moment (PID 430416, the executor's), and its `.hel846-plant.md` files showed up inside my
  run's baseline cases. This was interference between two runs, not a defect. That is why the clean-worktree run
  above is the evidence of record.

Mutation proofs for the three repointed hel846 cases, run by me. Each mutation was applied with `git apply` in the
clean worktree and reverted before the next. In every case the repointed case fails under its own `case:` header:
- **Vacuity filter disabled** (`run.mjs:67` filter returns `false`): `case: docs surface root pointed at a
  nonexistent path on a mutated copy -> FAIL || FAIL - nonexistent surface root fails vacuously…`. Evidence:
  `.../eval-1/mut-vacuous.txt`.
- **Unknown-check throw disabled** (`collect.mjs:115`): `case: docs surface declares an unrecognized check name ->
  throws || FAIL` on both of its checks. Evidence: `.../eval-1/mut-unknown.txt`.
- **Duplicate-id throw disabled** (`collect.mjs:106`): `case: docs and delivery-evidence surfaces declare a
  duplicate id -> throws || FAIL` on both of its checks. Evidence: `.../eval-1/mut-dupid.txt`.

The executor's own mutation evidence files match these results.

Other checks:
- **Needle uniqueness.** `runMutatedScript` needs each mutation needle to occur exactly once. The three new needles
  match exactly one line each: `constants.mjs:14` for `docsRoot` and `:37` for the `docs` entry. All three cases ran
  their mutation rather than throwing on a needle mismatch.
- **Other hook gates:**
  - Changed-file eslint: exit 0 (21 files).
  - `npm run format:check`: exit 0.
  - `npm run typecheck`: exit 0.
  - `App.navigation.test.tsx` jest (3 workers): 11/11 pass.
- **Root `npm run lint`:** exit 1 with 34 errors. Every one is in `scripts/concertino/`, which `git check-ignore`
  confirms is ignored, and none is in this diff.
- **Use of `git commit -n`.** All four commits used it, and each commit message names CON-313. My lint run confirms
  the reason: root eslint fails only on the rendered files. With those excluded, the steps that eslint failure
  skips pass when re-run. I did not run the full hook (the other `check:*` scripts); the steps I ran are the ones
  this diff can affect. The use is disclosed and justified.
- **Evidence files.** Every file is raw runner output: it carries npm's `> …` header or the raw node/grep output.
  A grep for vendor-prefix and named high-entropy shapes across all committed evidence found no match (exit 1), so
  the planted value is absent. `mutation-moved-doc-planted-red.txt` names `docs/mobile-pwa-handoff.md:470` and not
  the value. `red-gate-notes-missing.txt` is the pre-edit `VACUOUS SURFACE: "notes"` run, committed in `9c2681884`
  before the gate edit.
- **Gate-chain isolation.** `check-gate-chain-change.sh` prints `GATECHAIN yes` and one `SCRIPT` line, for the gate
  entry. Its transcript reports a PASS verdict and a PASS real-repo tripwire, and the worktree list is identical
  before and after. Transcript:
  `/home/matt/Development/helio/.concertino/runs/HEL-2231/evidence/.concertino/gate-chain-isolation-evidence/scripts__check-no-credential-in-agent-surface.mjs.md`.
- **Code quality.** The diff deletes code and edits comments only. It leaves no dead imports: `hel846NotesPlant` is
  removed from all three selftest modules. It adds no new abstraction, and no file grows past ~400 lines.
  `docs/mobile-pwa-handoff.md` (469 lines) is a markdown spec moved without change. It is not source, and the
  design's D1 justifies not splitting it, because code cites its `§` anchors.

### Phase 3: UI Review — N/A
The `frontend/**` changes are comment-only path edits, so there is no runtime or UI behaviour change. The driver
brief says to start no servers.

### Overall: PASS

### Non-blocking Suggestions
- **Concurrent runs (process note).** The executor committed `290961ec5` and ran the selftest in the delivery
  worktree while this evaluation was running. The selftest writes fixed-path plant files at the repo root, so two
  runs in one worktree interfere: my first run failed 16 cases for that reason alone. Gates should not run in a
  worktree that another agent is using at the same time.
- **Before the final gate.** Merge `origin/main` before the final gate (driver brief). The HEL-2216 lane will edit
  `CONTRIBUTING.md`, but in a different hunk.
- **`evidence/citation-grep.txt`.** It does not record the grep command that produced it. A one-line header naming
  the command and its exclusions would make it self-describing. This is cosmetic.
