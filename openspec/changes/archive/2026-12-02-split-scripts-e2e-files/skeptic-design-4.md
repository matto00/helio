## Skeptic Report — design gate (round 4, skeptic-design-4.md)

Reviewed at HEAD 7ac718671905ce190b3d61a332ab05d5da144f84. The planning artifacts are untracked in the change dir.

### What I verified (with evidence)

- Spawn-cwd guard: `READY ambient=/home/matt/Development/helio branch=task/split-scripts-e2e-files/HEL-1946`.
- I read driver-brief.md, ticket.md, design.md, tasks.md, the workflow-state.md CONSTRAINTS and skeptic-design-3.md.
  Option R (the owner ruling) is settled, so I judged only how it is specified.
- **Round-3 CR1 is resolved.** tasks.md [C7] now pins source text to "the files it actually reads". For the
  credential guard, that is the entry plus its modules per C8. It keeps "no new module ever value-imports an entry"
  and the schema-drift repoint. workflow-state C7 says the same thing, and it no longer contradicts C8 or D2(R).
- **Round-3 CR2 is resolved.** tasks.md [C6] and workflow-state C6 now describe D5(e)'s recursive flatten: leaves
  are keyed by source scope chain, and only pre-declared differences are allowed. Both list the two green
  demonstrations and the red one. Task 5.2a names `evidence/decl-parity-green.txt` next to `decl-parity-red.txt`.
- **Round-3 CR3 is resolved.** D4 now says shared helpers go only into a NEW `e2e/support/<stem>.ts` or a new
  `<stem>/` module, never into a pre-existing support module. It names the hel1582-mobile-pipeline and hel1733 cases
  explicitly, and D5(e)'s union now says "the NEW support module". I checked the ground truth: none of the 36 specs
  over 400 lines (`git ls-files 'e2e/*.spec.ts' | xargs wc -l`, 36 files) has a stem that already exists as
  `e2e/support/<stem>.ts`, `<stem>/` or `<stem>.*`. Every "new" helper module path is therefore actually new.
- **Round-3 non-blocking notes are all addressed:**
  - D5(e) no longer cites the credential header as a comment-only move.
  - D6(a) uses `git diff --no-renames --name-status`, counts a rename as a removal plus an addition, and notes that
    all evidence is `.txt`.
  - D2(R) rewrites EVERY `./check-no-credential-in-agent-surface/` prefix. It asserts the count is non-zero and equal
    to the number of prefixes in the entry, so a copy cannot silently run the real modules.
- **Other per-spec gates can still be met by a correct split.** `check-e2e-user-cleanup.mjs` and
  `check-e2e-evidence-paths.mjs` walk the e2e tree with `readdirSync`. A verbatim helper move carries its own
  `recordRegisteredUser(`/`evidencePath(` calls with it, and D4 requires every gate to pass on every part. Nothing in
  the plan forces a correct split to go red here.

### Verdict: CONFIRM

All three round-3 change requests and the non-blocking notes are resolved in the artifacts. I found no remaining
contradiction between tasks.md, workflow-state CONSTRAINTS and design.md. I also found no path that would let a
behaviour change through the D5/D6 proofs, or make a correct split fail its own proof.

### Non-blocking notes

- D3 allows a flat `e2e/support/<stem>-<topic>.ts` form for support splits. If `hel1733-draft-outputs-shapes.ts`
  used the flat form with topic `drafts`, it would claim `hel1733-draft-outputs-shapes-drafts.ts`, the same path D4
  reserves for that spec's new helper module. Prefer the `<stem>/` directory form there, or pick a different topic.
- D8 has a stray space ("JSON fixtures . The PR"). This is cosmetic.
