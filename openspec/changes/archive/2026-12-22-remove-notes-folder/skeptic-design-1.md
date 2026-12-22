## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed at HEAD a7a4c4c5db8233c2c3d0b123c5c6ecf3a57c2fe6. The change directory is untracked. Nothing is implemented
yet.

### What I verified (with evidence)

- **Spawn guard:** `assert-cwd.sh` printed `READY ambient=/home/matt/Development/helio/.concertino/scratch/driver branch=task/remove-notes-folder/HEL-2231`.
- **Artifacts read:** ticket.md, proposal.md, design.md, tasks.md, specs/agent-surface-credential-gate/spec.md, and
  the driver brief p2231.txt lines 16-92. `openspec validate remove-notes-folder --strict` printed "Change
  'remove-notes-folder' is valid".
- **Citation list, re-derived with git grep only.** I ran
  `git grep -n -I -e 'notes/' -- ':!openspec/changes/archive' ':!docs/superpowers' ':!openspec/changes/remove-notes-folder'`
  plus one git grep for the basename of each of the 8 notes files. Every hit matches the design.md table:
  - `.dockerignore:52`, `.gitignore:98`, `CLAUDE.md:153`, `CONTRIBUTING.md:186,206`.
  - `e2e/README.md:296`, the devplan's line 24, `frontend/app.html:29`, `frontend/pwa-assets.config.ts:3`.
  - 13 files under `frontend/src/`, 14 sites. That count includes `App.mobile.css:156` (the bare basename) and `:169`.
  - The gate and selftest sites.
  - The unrelated hits: `ProposalReview.test.tsx:190`, `scripts/release/backfill-tags.sh:35,53`, and the `roadmap.md`
    strings in `hel904-real-dump.sql`.

  None of the other 7 notes files is cited live. That gives 17 citing files, which matches the ticket. The moved doc
  contains no `notes` string and no relative link to a sibling notes file (it has one external link only). The `git mv`
  keeps the directory depth the same, so a link inside it cannot break.
- **The main checkout's `notes/` has no untracked or ignored files** (`git status --short --ignored notes/` is empty).
  So when this merges, pulling it removes the directory cleanly and does not leave a stray top-level dir behind. The
  coverage-drift guard (`coverage.mjs` `computeDriftErrors`, which uses `readdirSync(repoRoot)`) would fail on such a
  dir, as the design's "first run" answer says.
- **Repointing the three hel846 general cases keeps their coverage.** I read hel846-cases.mjs:205-259, harness.mjs
  `runMutatedScript` (lines 218-260) and collect.mjs:107.
  - **Case 6:** the needle `const docsRoot = join(repoRoot, "docs");` occurs exactly once (constants.mjs:14), and
    `runMutatedScript` throws on any count other than 1. With that root pointed at a nonexistent path, `docs` also
    becomes an unclassified top-level dir, so `'"docs"'` would show up in stderr through COVERAGE DRIFT anyway. The
    case still requires `VACUOUS SURFACE`, though, so removing the vacuity failure turns it red. The old notes case
    behaved the same way.
  - **Case 7a:** the docs SURFACES line (constants.mjs:38) is unique once the notes row is gone.
  - **Case 7b:** with id `"delivery-evidence"`, the duplicate is the openspec entry. collect.mjs:107 throws with
    `duplicate id "${surface.id}"` on the later entry, so the assertion `duplicate id "delivery-evidence"` is correct.
  - **Lost coverage:** only the notes iteration of case 1, which belongs to the surface being removed.
- **D1 (469-line doc not split).** CONTRIBUTING.md:24 says the ~400-line split rule applies to a "source file". This is
  a markdown spec moved by a pure rename: git records it as a rename and adds no lines to it. Splitting it would break
  the `§W…`/`§4.1` anchors that 14 code comments cite. No repo check measures markdown length: no tracked
  `scripts/*length*|size*|lines*`, and none in the `check:*` list. I agree the brief's "creates or grows" rule is aimed
  at new content, not a rename. The PR body stating this is enough.
- **Gate-Chain Implications Checklist answers.**
  - `.husky/pre-commit:30-31` runs both programs.
  - `git grep process.env|execSync|"\.git"` over the gate and selftest finds only `HEL996_FORCE_SKIP_SELFTEST`,
    `CRED_SELFTEST_LOG_RESOLUTION` and `CI`. This change touches none of them, and no git metadata read was found.
  - Roots come from `import.meta.url` (constants.mjs:8).
  - The plant and mutated-copy writes are as stated.
  - The answers are true.
- **Red-first plan (D5).** Deleting `notes/` while constants.mjs:15/39 are unchanged must make run.mjs:71 emit
  `VACUOUS SURFACE: "notes"`. That is a genuine red for the exact defect the gate edit fixes. The design names the
  hook-refusal fallback.
- **Mutation proof (D8).** Planting into the moved file itself, not into `docs/.hel846-plant.md`, shows that the moved
  file sits in the scanned `docs` surface. That is the AC's requirement. The value is built at runtime and kept out of
  the evidence, as C12/C1 require.
- **Spec delta vs live spec.** The live `openspec/specs/agent-surface-credential-gate/spec.md:15,27` names the notes
  tree. The MODIFIED requirement removes it, adds a scenario with no notes surface, and adds a docs-plant scenario.
  These are the only notes mentions in the specs tree that belong to this gate.
- **Scope.** The CONTRIBUTING.md edits are limited to lines 186 and 205-206. The HEL-2216 Feature-flags section is
  untouched, and the file cannot grow (410 lines). There are no runtime or schema changes. Every AC is covered by a
  task: notes gone (1.1, 4.2), no live citation (3.x, 4.1), gate and selftest green (2.6), docs mutation (2.8).

### Verdict: CONFIRM

### Non-blocking notes (carry into execution; the evaluator should check them)

1. **D3/task 2.2 miss some `notes` word mentions in the gate.**
   - **What D3 lists:** entry comment lines 52/84/94/107, `checks.mjs:81` and `run.mjs:102`.
   - **What it misses:**
     - `constants.mjs:130`: "delivery-evidence/docs/notes surfaces".
     - `constants.mjs:138`: "these three surfaces are markdown delivery transcripts", which becomes two.
     - The entry's `notes` block, which runs across lines 84-86, not just 84.
     - Selftest: `paths.mjs:66` ("three surfaces"), `harness.mjs:50` ("all three plant paths"),
       `hel846-cases.mjs:22-23` ("three new surfaces") and the case log strings at :208/:225/:243.
   - **Why it matters:** the proposal's "every `notes` mention in the gate's comments" covers these, but task 4.1's
     `git grep "notes/"` would not catch `docs/notes ` or "three".
   - **Fix:** add `git grep -n -w -e notes -e three -- scripts/check-no-credential-in-agent-surface.mjs scripts/check-no-credential-in-agent-surface scripts/check-no-credential-in-agent-surface-selftest`
     to 4.1 and review each hit.
2. **Task 2.7: tie each red to the hel846 case.** Removing the duplicate-id throw or the vacuity failure also turns the
   hel956 cases red, and hel956 uses the same check name ("duplicate id crashes the mutated copy"). The evidence must
   show the FAIL line under the repointed hel846 `case:` header, not just "the selftest went red".
3. **Task 4.1: exclude the change's own directory.** It should also exclude `openspec/changes/remove-notes-folder/`,
   since ticket.md, design.md and the red evidence name `notes/` by design.
4. **Case log strings in hel846-cases.mjs.** The executor rewrites them anyway ("notes surface root…", "docs/notes
   surfaces declare a duplicate id"). Keep them accurate: say "docs surface…" and "docs entry duplicates the
   delivery-evidence id".

### Follow-up triage

None.
