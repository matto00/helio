## Context

`notes/` holds 8 tracked files, last changed 2026-08-29. Premise validation (persisted as
`.concertino/runs/HEL-2231/evidence/premise-validation.md` in the main checkout) re-derived the live citations with
`git grep` outside `openspec/changes/archive/` and `docs/superpowers/`:

| Hit | Class | Action |
| --- | ----- | ------ |
| `.dockerignore:52` `notes/` | live, the folder | delete the line |
| `.gitignore:98` `/notes/.hel846-plant.md` | selftest plant path | delete the line (goes with the removed selftest case) |
| `CLAUDE.md:152-153` iron-laws handoff pointer | live pointer to a file being deleted | drop the sentence (D6) |
| `CONTRIBUTING.md:186`, `:205-206` | credential-gate surface list | drop `notes/` (D7) |
| `e2e/README.md:296`, `e2e/device-plans/hel450-android-chrome.devplan.ts:24` | mobile spec citation | repoint |
| `frontend/app.html:29`, `frontend/pwa-assets.config.ts:3` | mobile spec citation | repoint |
| 13 files under `frontend/src/` (14 sites, incl. `App.mobile.css:156`, a bare `mobile-pwa-handoff.md` with no `notes/` prefix, and `App.navigation.test.tsx:274`, a comment in a test) | mobile spec citation | repoint |
| `scripts/check-no-credential-in-agent-surface.mjs` (comments 52/84/94/107), `.../constants.mjs:15,39`, `.../checks.mjs:81`, `.../run.mjs:102` | the gate's notes surface | D3 |
| `scripts/check-no-credential-in-agent-surface-selftest/{paths,harness,hel846-cases}.mjs` | selftest for the notes surface | D4 |
| `frontend/src/features/dashboards/ui/ProposalReview.test.tsx:190` (`/remove panel notes/i`) | unrelated string | untouched |
| `scripts/release/backfill-tags.sh:35,53` (`$OUT/notes/`) | unrelated (release-notes output dir) | untouched |
| `backend/src/test/resources/db/fixtures/hel904-real-dump.sql` (`roadmap.md` inside dumped data) | unrelated data | untouched |

None of the other 7 files (`comment-corpus-analysis.md`, `future-features.md`, `orchestration-flow.html`,
`orchestration-iron-laws-handoff.md` apart from the CLAUDE.md pointer, `roadmap.md`, `roadmap-v2.md`,
`uploads-filesystem-layout.md`) is cited by a live file. `uploads-filesystem-layout.md` is not cited anywhere; the live
uploads doc is `docs/uploads.md`.

A parallel lane (HEL-2216) edits `CONTRIBUTING.md` (a new "Feature flags" section near line 169). The driver ruled:
edit only the credential-gate lines, never that section, and merge `origin/main` before the final gate.

## Goals / Non-Goals

**Goals:** `notes/` gone; no live file cites a `notes/` path; credential gate and its selftest pass; a mutation shows
the `docs` surface still catches a planted key in the moved file; no selftest coverage of a general mechanism is lost.

**Non-Goals:** editing archived openspec changes or `docs/superpowers/`; rewriting the mobile spec's content; any
runtime behaviour change.

## Decisions

**D1. Destination `docs/mobile-pwa-handoff.md`, a pure `git mv`.** Same basename, so a reader who searches the old
name (archived changes and `docs/superpowers/` still cite it by that name) finds it, and git records a 100%-similarity
rename (`git log --follow` keeps the history). Content is not edited: its `§W…`/`§4.1` section anchors are what the 14
code citations point at. The file is 469 lines. It is a markdown spec, not a source file (CONTRIBUTING's ~400-line
rule is about source files), and the PR adds no line to it; splitting it would break every `§` citation. So it is not
split; the PR body states this. `docs/README.md` gets one clause naming it (the README enumerates the docs).

**D2. Citation edits are comment-only.** Each `notes/mobile-pwa-handoff.md` becomes `docs/mobile-pwa-handoff.md`;
`App.mobile.css:156`'s bare `mobile-pwa-handoff.md` becomes `docs/mobile-pwa-handoff.md`. No test asserts on the path
string (`App.navigation.test.tsx:274` is a comment), so no assertion changes. Prettier may re-wrap a touched comment;
that is accepted.

**D3. Gate: remove the `notes` surface.** Delete `notesRoot` and its `SURFACES` entry in `constants.mjs`. Update the
entry's header comment (lines 52, 84, 94, 107) so it no longer lists a `notes` surface; the history line records that
HEL-2231 removed it with the folder. `run.mjs:102`'s failure hint becomes "openspec/ and docs/ must never carry…".
`checks.mjs:81`'s comment drops "notes". `docs` stays a surface, so the moved file stays scanned. No other check or
surface changes.

**D4. Selftest: drop the notes case, repoint the three general cases at `docs`.**
- Case 1's loop loses its `["notes", hel846NotesPlant]` row; `hel846NotesPlant` leaves `paths.mjs`, `harness.mjs`
  (`removeHel846Plants`) and the import list; the `paths.mjs` comment drops `notes/`.
- Case 6 (vacuous root): mutate `const docsRoot = join(repoRoot, "docs");` to a nonexistent root and assert
  `"docs"` + `VACUOUS SURFACE` in stderr.
- Case 7a (unrecognised check name): mutate the `docs` entry's `checks` to `["deliverySecretTypo"]`.
- Case 7b (duplicate id): mutate the `docs` entry's id to `"delivery-evidence"` and assert
  `duplicate id "delivery-evidence"`.
- `runMutatedScript` throws unless its needle occurs exactly once across the entry and modules, so a needle that no
  longer matches fails loudly rather than running an unmutated copy.
- Each repointed case is proven to still catch its defect: on a detached scratch worktree
  (`git worktree add --detach`), break the behaviour it guards (remove the vacuous-surface failure, the
  unknown-check throw, the duplicate-id throw in turn) and show the selftest goes red on that case; output saved whole.

**D5. Red first (C12).** Before editing the gate, delete `notes/` (with the doc moved) and run
`npm run check:no-credential-leak` as-is: it must fail with `VACUOUS SURFACE` naming `notes`. That run's verbatim
output is committed as `.txt` evidence under the change directory before the gate is edited. If the pre-commit hook
refuses that commit (the gate is in the hook), keep the `.txt` and say so in the PR.

**D6. CLAUDE.md, minimal.** Before:
```
The orchestration system is provided by **Concertino** (`concertino.config.json` →
`concertino sync` renders the `concertino-*` agents and `/concertino-deliver`).
Design and architecture notes for the original in-repo system live in
`notes/orchestration-iron-laws-handoff.md` (historical).
```
After: the last two lines are deleted; the first two stay. Nothing else in CLAUDE.md changes.

**D7. CONTRIBUTING.md, minimal, no growth.** Line 186 "`openspec/`, `docs/` and `notes/` — the trees" becomes
"`openspec/` and `docs/` — the trees"; lines 205-206 "every file under `openspec/`, `docs/` or `notes/` — including"
become "every file under `openspec/` or `docs/` — including". The file is 410 lines and must not grow. The HEL-2216
"Feature flags" section is not touched.

**D8. Mutation proof for the moved file (driver ask, AC).** With the change in place, plant a vendor-prefixed value
built at runtime (never typed into a tracked file) into `docs/mobile-pwa-handoff.md` in the worktree, run the gate
(expect exit 1 naming that file and not the value), restore the file with `git checkout --`, run again (expect exit 0
and no `notes` in the per-surface breakdown). Both runs saved whole by redirect; the evidence must not contain the
value.

## Gate-Chain Implications Checklist

`.husky/pre-commit` runs `npm run check:no-credential-leak` and `npm run check:no-credential-leak:selftest`, so this
change touches the commit-gate chain. The executor runs `scripts/concertino/check-gate-chain-change.sh` against the
review base and, for every `SCRIPT` line it prints, `scripts/concertino/test-gate-in-isolation.sh HEL-2231 <script>`
(TMPDIR outside any git repo, per C13), keeping each transcript.

**What does it execute?** The same two node programs as today: the gate entry and its selftest, plus their sibling
modules. This change only deletes one `SURFACES` entry and one root constant, edits comments and one hint string, and
retargets three selftest mutation strings. It adds no command, subprocess or dependency.

**What environment does it inherit, and from where?** Unchanged: the hook's environment from git/husky (cwd = the
repository root, any `GIT_*` variables git sets for hooks). Neither program reads `GIT_*` or any env var this change
touches; paths are computed from `import.meta.url`.

**Does it write anything outside its own sandbox?** No new writes. The selftest still writes only its existing
gitignored `.hel846-*` plant files under `openspec/` and `docs/` and mutated script copies under `scripts/`, each
removed in `finally`/at startup. The `notes/.hel846-plant.md` write disappears with the notes case.

**Does it behave differently from a linked worktree than from a main checkout?** No. Roots are resolved relative to
the script's own location, so both run against whichever checkout holds the script; neither reads `.git` metadata.

**What happens on its first run?** On a tree without `notes/` the gate scans the remaining surfaces and passes
(the old gate failed there with `VACUOUS SURFACE "notes"`, the red run in D5). On a tree that still has a stray
untracked `notes/` directory nothing scans it; the coverage-drift guard then classifies it as an unknown top-level
directory and fails, which is the intended behaviour for an unclassified tree (verify in 2.6; if it does, record it
in the PR).

## Risks / Trade-offs

- A citation missed by grep (e.g. a bare basename) stays stale → the evaluator re-runs both
  `git grep -n "notes/"` and `git grep -n "mobile-pwa-handoff"` outside archive/superpowers and expects only the
  unrelated hits listed above plus `docs/mobile-pwa-handoff.md` citations.
- Merge with HEL-2216 on `CONTRIBUTING.md` → separate hunks; merge `origin/main` before the final gate.
- The rendered `eslint .` failure on `scripts/concertino/**` (CON-313) may block the hook → follow the brief's
  `git commit -n` procedure and say so in the PR.
