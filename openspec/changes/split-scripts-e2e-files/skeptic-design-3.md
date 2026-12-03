## Skeptic Report — design gate (round 3, skeptic-design-3.md)

Reviewed at HEAD 7ac718671905ce190b3d61a332ab05d5da144f84. The planning artifacts are untracked in the change dir.

### What I verified (with evidence)

- Spawn-cwd guard: `READY ambient=/home/matt/Development/helio branch=task/split-scripts-e2e-files/HEL-1946`.
- **Owner ruling is real.** `.concertino/runs/HEL-1946/events.jsonl` line 9 is `escalation.answered`,
  `answer_source: "human"`. It answers "retarget-harness" with these conditions: every existing mutation case kills,
  a missing string still throws, and one new moved-code mutant is killed. It also acknowledges HEL-1849. Option R is
  therefore settled, and I only judged how well it is specified.
- **Option R is sound and implementable against the real harness.** I checked each point below.
  - `runMutatedScript` (selftest :276-287) reads only `scriptPath`, so it needs the exactly-once check widened to the
    entry plus the modules. D2 specifies that widening and keeps the throw.
  - There are five distinct `destPath`s: :60, :83, :105-109 and :298. Each one gets its own
    `<destPath-without-.mjs>-mods/` directory under `scripts/`, which is the same depth as
    `scripts/check-no-credential-in-agent-surface/`. A module's recomputed `repoRoot` (`../..`) therefore resolves to
    the real repo from the mutated copy as well.
  - When the find string is in the entry, the copy at `scripts/.hel*-mutated-*.mjs` imports the real modules through
    `./check-no-credential-in-agent-surface/`, which is unchanged behaviour. This covers both entry-guard cases (:865,
    :883). The basename backstop (:1009-1024) stays in the entry.
  - The find strings are top-level and indentation-sensitive (for example :1005 `"  {\n    id: \"delivery-evidence\""`),
    so a verbatim top-level move preserves them.
  - The new `.gitignore` lines (`/scripts/.hel...-mods/`) contain an inner `/`. The selftest's
    `parseRootIgnoredDirs` regex `^\/?([^/*?[\]\\]+)\/$` therefore does not pick them up, and the
    `.gitignore`/`IGNORED_TOP_LEVEL` consistency case (:1224) is not disturbed.
  - Removing the mods directory "in the same cleanup that removes destPath" covers both startup (:349-363) and
    `finally`, because the existing `remove*` functions are called in both places.
  - `selfPath` (:37) would point at a module if the forced-skip cases (:1145, :1171) moved into one. That is caught by
    D5(e) allowed difference (3), which requires the resolved path to be shown equal.
  - `let failures` (selftest, about :204) and `skippedCases` are mutable state that `check`/`skip` write. D2's
    "mutable state stays in one module" rule plus ESM live bindings makes this workable without changing any leaf.
- **Entry size under R.** The header is 205 lines. Add imports and re-exports, plus the entry guard and backstop with
  their comments (about :975-1024). That comes to roughly 270-290 lines, well under 400.
- **Round-2 CR3 (deterministic credential count) is resolved.** I ran it myself: `git archive 7ac718671 | tar -x` into
  scratch, then `node scripts/check-no-credential-in-agent-surface.mjs` from that tree. It exited 0 with
  `OK (17143 files scanned: 18 assistant-surface, 23 fixture, 238 mcp, 16835 delivery-evidence, 21 docs, 8 notes,
  0 violations)`. The guard imports only node builtins, so a tree with no `node_modules` works. An archive holds
  tracked files only, so no `.env` is copied. I removed the scratch tree by its exact path afterwards.
- **Round-2 CR2 (recursive D5(e)) is resolved in design.md.** The comparison is now flattened through describe, loop,
  `if`, `try`/`finally` and wrapper levels. Leaves are keyed by source scope chain. The four structural allowed
  differences are pre-declared, including the `here` recomputation (`e2e-shard.selftest.mjs:32`, :209, confirmed).
  The design requires two green demonstrations (the single-describe `hel1794-viewer-read-only.spec.ts` and the
  credential selftest's `try`/`finally`) and one red demonstration on a moved helper.
- **Round-2 CR1 is resolved by the ruling.** Header back-references (:219, :721, :763) are reworded and listed as
  allowed difference (4). There is no README move, so the non-blocking note about verbatim Prettier output is moot.
- The `check-schema-drift.selftest.mjs:154-160` repoint plan matches the code.

### Verdict: REFUTE

Option R and the two round-2 design items are now specified soundly in design.md. tasks.md did not follow the
revision, though. Its binding Standing Constraints still state the round-2 positions, and two of them directly
contradict the ruled design. An executor bound by C7 cannot carry out C8. There is also one remaining gap in D5(e)
where a correct split goes red. All three fixes are text-only and small.

### Change Requests

1. **tasks.md [C7] contradicts [C8] / option R.** C7 still says "the credential guard's mutation-target code and every
   reader of it stay in the entry". Option R moves exactly that code (the roots, `SURFACES`, `isSyntheticSecretLiteral`,
   `runChecksForSurface`, `IGNORED_TOP_LEVEL`, `main`) into `scripts/check-no-credential-in-agent-surface/*.mjs`.
   Reword C7 so the pin follows whatever files the reader actually reads. For the credential guard, the harness reads
   the entry plus its modules per C8/D2 option R. Keep "no module value-imports an entry" and the schema-drift repoint.
   The orchestrator's `workflow-state.md` CONSTRAINTS C7 text ("pins that text in the entry") should be aligned at the
   same time.
2. **tasks.md [C6] (and workflow-state C6) still describe the round-2 top-level comparison.** It reads "top-level
   statement multisets equal between base and entry+modules". That is the version round 2 showed to be red by
   construction for 23 specs and the credential selftest. Restate it as design D5(e): a recursive flatten, leaves keyed
   by source scope chain, and only the pre-declared allowed differences (1)-(4). Task 5.2a should also list the two
   required green demonstrations (`evidence/decl-parity-green.txt`) next to the red one.
3. **D5(e) goes red on a correct split when shared helpers move into an existing support module.** D4 allows a spec's
   shared helpers to go to "the existing support module that already serves that spec". D5(e) then compares the
   removed spec against "parts plus the support module that received its shared helpers". That union also contains
   all of that module's pre-existing leaves. The module's own per-file comparison then gains the moved-in leaves.
   Both comparisons fail with an unlisted difference, which is the failure mode round 2 tried to remove. This case is
   likely here:
   - `hel1582-mobile-pipeline-*.spec.ts` (690 and 560 lines) are served by `e2e/support/hel1582Phone.ts`, which is
     itself being split.
   - `hel1733-draft-outputs-shapes-drafts.spec.ts` (411) is served by `e2e/support/hel1733-draft-outputs-shapes.ts`
     (488, being split).

   Specify one rule:
   - **Either** a spec's shared helpers always go to a NEW `e2e/support/<spec-stem>.ts` (or a new `<stem>/` module),
     never into a pre-existing module;
   - **or** the head side for a receiving module is its head leaves minus its base leaves, counted toward the spec
     that donated them, and the receiving module's own comparison excludes those leaves. The excluded leaves are
     listed per donor in `evidence/decl-parity.txt`.

### Non-blocking notes

- D5(e)'s allowed list still says "the comment-only moves named in this design (e.g. the credential guard header)".
  Under R the header no longer moves, so drop that example.
- D6(a) arithmetic: pass `--no-renames` (or `-M` consistently) to `git diff --name-status`, so that a rename shows up
  as one add plus one remove rather than an `R` line. Also note that a binary file under `openspec/` is not counted by
  `allNonBinary`; all evidence is `.txt`, so this is theoretical.
- Option R wording says "its module import specifier rewritten" in the singular. The entry will hold several import
  and re-export lines. The rewrite should replace every `./check-no-credential-in-agent-surface/` prefix, and it
  should assert that the count of replaced prefixes is non-zero, so that a silent no-rewrite (the copy running the
  real modules) is impossible.
