## Skeptic Report — design gate (round 4, skeptic-design-4.md)

Reviewed at HEAD cc62a4d389e06610d458d77d16057f74771b2e61. ticket.md, proposal.md, design.md and tasks.md are
uncommitted revisions in the worktree; I reviewed the working-tree copies.

Verdict: ESCALATION
Question: brace-expansion, the direct dependency of every minimatch copy in scope, has a HIGH maintainer-published
advisory not yet in the global database (GHSA-6jwq-xf8q-xcwh), and path-scurry (glob 14.0.6's dependency) has a LOW one
(GHSA-86h8-372j-hxmj). Every brace-expansion and path-scurry copy in the root and frontend lockfiles is in range. Proceed
as scoped, or widen?
Options: proceed-as-scoped (name both in the PR), widen-brace-expansion-lockfile-only (5.0.13 / 2.1.8 / 1.1.22, every
copy root+frontend; path-scurry stays open), widen-brace-expansion-and-path-scurry-3.0.2, halt
Context: The binding rule (Restated scope 4 and C3) is "Any further advisory: escalate". These are two further
advisories, found by the same repository-advisory sweep that found w3gc (round 2) and the minimatch four (round 3). Both
are published on the repository and return 404 from the global database, so `npm audit` passes today.

- **GHSA-6jwq-xf8q-xcwh (brace-expansion, HIGH).** Published 2026-11-11T12:33Z. "Unbounded parsing and expansion work
  causes CPU denial of service". Range `< 1.1.22, >= 2.0.0 < 2.1.8, >= 3.0.0 < 3.0.10, >= 4.0.0 < 5.0.13`. Patched in
  5.0.13, 2.1.8 and 1.1.22, all published 2026-11-11 between 12:27Z and 12:32Z.
  - Root lockfile, all dev and all in range: `node_modules/brace-expansion` 5.0.12, used by the 11.x minimatch copies,
    and `node_modules/minimatch/node_modules/brace-expansion` 2.1.7, used by minimatch 3.1.5. The root override
    `minimatch@3.1.5 > brace-expansion ^2.1.4` admits 2.1.8.
  - Frontend lockfile, all dev and all in range: `node_modules/minimatch/node_modules/brace-expansion` 5.0.12,
    `node_modules/brace-expansion` 2.1.7 (used by filelist's minimatch 5.1.9, `^2.0.1`), and
    `node_modules/test-exclude/node_modules/brace-expansion` 1.1.21 (`^1.1.7`).
  - helio-mcp has none.
  - Every range admits the patched release without an override, though I did not resolve it.
  - Severity is high, above the moderate audit-ci threshold. Once the advisory reaches the global database, the root and
    frontend audit-ci are expected to go red again.
  - minimatch 11.0.8, this change's own target, declares `brace-expansion ^5.0.12`. Moving minimatch therefore does not
    clear this advisory.
- **GHSA-86h8-372j-hxmj (path-scurry, LOW).** Published 2026-11-29T04:18Z. `stream()`/`iterate()` follow symlinks
  despite `follow:false` when the realpath cache is warm. Range `<= 3.0.1`, patched 3.0.2.
  - Root `node_modules/path-scurry` is 3.0.0. cc62a4d38 hoisted it there from three nested 3.0.0 copies.
  - Frontend `node_modules/path-scurry` is 3.0.0.
  - Low severity is below the threshold, so this is a PR-naming question like GHSA-3924 and GHSA-c6wh.
- **Interaction with Decision 6.** Decision 6's suggested `--before=2026-11-12` cutoff admits brace-expansion 5.0.13
  (2026-11-11T12:27Z). Whether a minimatch re-resolve pulls it in depends on npm and cannot be predicted. The answer to
  this escalation should therefore say whether a brace-expansion move made that way is wanted or is a stop.

### What I verified (with evidence)

- **Spawn guard.** `READY ambient=/home/matt/Development/helio branch=task/bump-frontend-glob-1406/HEL-1909`.
- **Owner ruling.** In the main checkout's `.concertino/runs/HEL-1909/events.jsonl`, line 26 is `escalation.answered`
  with `answer_source: human`: "widen-minimatch-11.0.8: move every minimatch copy in root and frontend lockfiles
  (including the @typescript-eslint/typescript-estree copies) to exactly 11.0.8; low GHSA-3924 stays open". It answers
  line 24, whose question was explicitly about "minimatch 11.0.5/11.0.8". ticket.md Restated scope 4 matches.
- **Round-3 item 1: DONE.** design.md Decision 1 now has an "As executed (cc62a4d38)" paragraph. It records the root
  minimatch 11.0.5 -> 11.0.8 move (glob-nested, dev) and the path-scurry 3.0.0 / lru-cache 11.5.3 hoist. It says the move
  crossed the stop rule and was accepted by owner ruling (Restated scope 3) on condition that it is listed in the PR.
  I parsed the committed root lockfile and it agrees: `node_modules/glob/node_modules/minimatch` 11.0.8,
  `node_modules/path-scurry` 3.0.0, `node_modules/path-scurry/node_modules/lru-cache` 11.5.3. At base 3c2bff186,
  path-scurry was three nested 3.0.0 copies.
- **Round-3 item 2 (apply the answer): DONE.**
  - The minimatch target appears in Restated scope 4, the proposal's What Changes and Non-goals, Decision 6, C2 and
    tasks 1.5b and 2.1.
  - GHSA-3924 and GHSA-c6wh (with the test-exclude glob 7.2.3 note) are named for the PR in ticket.md, Decision 6 and
    task 2.5. Neither is raised as a follow-up.
- **minimatch inventory (parsed lockfiles at HEAD).**
  - Root:
    - typescript-estree nested 11.0.5. Its range is `^10.2.2`; the root override `@typescript-eslint/typescript-estree >
      minimatch ^11.0.1` applies to it and admits 11.0.8.
    - glob-nested 11.0.8 (`^11.0.5`).
    - hoisted 3.1.5, required by eslint, `@eslint/*`, eslint-plugin-react and test-exclude at `^3.x`.
  - Frontend:
    - hoisted 11.0.5. glob (`^11.0.5`) is its only requirer.
    - filelist nested 5.1.9 (`^5.0.1`).
    - test-exclude nested 3.1.5.
    - There is NO typescript-estree entry in the frontend lockfile. The frontend override for it applies to nothing.
      Restated scope 4 correctly does not list one.
  - helio-mcp has no minimatch.
  - `npm view`: 11.0.8 (2026-11-11T09:50Z) has the same dependencies as 11.0.5 (`brace-expansion ^5.0.12`,
    `@isaacs/nonrecursive-glob-match ^1.1.0`). 11.0.9 is dated 2026-11-16, so the `--before=2026-11-12` cutoff selects
    11.0.8.
- **The orchestrator's "every 11.x copy" reading: sound.** I am not escalating it separately, for four reasons:
  1. The question the owner answered was scoped to "minimatch 11.0.5/11.0.8".
  2. The 3.1.5 and 5.1.9 copies are outside every listed minimatch advisory range (c859 starts at 7.4.0; the others
     start at 11.0.x).
  3. Moving them would need an override, which the owner's ruling forbids.
  4. A literal reading would force eslint 9 / jake onto an incompatible major.

  This reading is the orchestrator's interpretation. The owner did not rule on it. See non-blocking note 1.
- **Further-advisory sweep.**
  - Repository advisories:
    - minimatch: the four already known, plus older ones not hitting 11.0.8.
    - glob: c6wh and qxr8, plus older ones.
    - cross-spawn: w3gc, m6qr and ghv9. None affects 7.1.2.
    - balanced-match, lru-cache, which, path-key and shebang-command: none.
    - brace-expansion and path-scurry: NEW, see above.
  - Global DB: brace-expansion's newest advisory is q2hr (`< 5.0.12`). The installed 5.0.12, 2.1.7 and 1.1.21 are just
    past its range, so audits pass today. GHSA-6jwq and GHSA-86h8 both return 404 from the global DB.
  - `@isaacs/nonrecursive-glob-match` has no repository in its npm metadata, so I could not check it.

### Items to fold into the revision once answered (I would otherwise REFUTE on these)

1. Apply the answer in ticket.md (Restated scope 5), the proposal's What Changes and Non-goals, design (a Decision 7 or
   an extension of Decision 6, with an exact target per major and a stop rule), C2 and tasks 1.5x, 2.1 and 2.5. If the
   ruling is to proceed, name GHSA-6jwq and GHSA-86h8 in the PR alongside GHSA-3924 and GHSA-c6wh.
2. Decision 6: state what happens if the minimatch re-resolve moves brace-expansion, `@isaacs/nonrecursive-glob-match`
   or balanced-match. As written, its stop rule only covers the 3.1.5 and 5.1.9 minimatch copies and overrides. It is
   silent on other collateral moves. Decision 5 has a general "only X should change, list anything else" rule, and
   Decision 6 should have the same.

### Non-blocking notes

1. Have the PR state the 11.x-only interpretation explicitly. For example: "the minimatch 3.1.5/5.1.9 copies were left
   unchanged as out of every advisory range; moving them needs an override". The owner should see the interpretation,
   not just its result.
2. The round-3 escalation's context text in events.jsonl line 24 said "root and frontend @typescript-eslint/
   typescript-estree minimatch 11.0.5". Only the root lockfile has a typescript-estree minimatch copy. The owner's
   answer echoes the plural "copies". The artifacts are correct: one root copy, plus the frontend hoisted copy.
