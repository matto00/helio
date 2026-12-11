## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed commit: 78c818382d1cf1366bda35fbbaa473aba54300dc. Review base resolved live: e7acd522a12a0f1c58f791158a48349b845ef7ae
(origin/main, the branch's parent). Files changed outside the change dir: `CLAUDE.md` (one line), `e2e/shard-weights.tsv`.

### Phase 1: Spec Review — PASS

- AC 1 (regenerate with `weights --list` per the README): met. The TSV header names the five runs and the `--list`
  regeneration form. I reproduced it independently, as follows:
  - I listed each run's artifacts through the GitHub API. All five runs are `main`/`push`/`success`. Their head SHAs are
    e7acd522a, 0c65851a6, dd7ea5b03, 76649ba9f and ae06224dc, and their attempts match evidence.md.
  - Each run has 8 `playwright-json-shard-*` artifacts. Two runs have a duplicate shard-6. The superseded ids
    (16499223491 and 16491648403) are the attempt-1 copies, created earlier, as evidence.md says.
  - I downloaded the 40 kept artifacts again by id into `.concertino/scratch/HEL-2074/eval-art/`.
    `diff -r` against the executor's `art/` found them identical for all five runs.
  - I ran `npm ci`, then `npx playwright test --list --reporter=json --project=dev` on the worktree, which gave
    `eval-list.json`.
  - I ran `node scripts/e2e-shard.mjs weights --list eval-list.json <5 run dirs>`. It exited 0 with empty stderr, and its
    output is byte-identical to the committed `e2e/shard-weights.tsv`. It is also identical when run with the executor's
    `list.json`. Exit 0 means `validateRunReports` accepted all 40 reports (unexpected 0, flaky 0).
- AC 2 (`plan` shows no defaulted specs): met.
  - After: `DEV_PORT=7506 node scripts/e2e-shard.mjs plan` matches `plan-after.txt` byte for byte. There is no
    `defaulted` line. Legs are 1977-1981 s weighted.
  - Before: I replayed the plan with the base TSV (`git show e7acd522a:e2e/shard-weights.tsv`) through the worktree's own
    `partition.mjs`/`printPlan`. The helper reproduces the real `plan` output exactly when given the new TSV. Its output
    matches `plan-before.txt` byte for byte: 13 defaulted specs, legs 1787-1790 s.
  - Leg-time half of AC 2: the "next main run well under 25 min" check depends on CI. Task 3.3 defers it to after the PR
    opens, by design (D5). Per the brief, that is not a FAIL item.
- The 13 new-spec weights in evidence.md match the committed TSV rows.
- Folded-in CLAUDE.md sentence: I checked it against e7acd522a. It matches the `panel.schema.json` `outputKind`
  description and `PublicPanelListResolver`/`OutputStandingOps.liveOutputKinds`:
  - present only on a live, resolvable Output panel, for every caller the route admits;
  - omitted on removed or unbound Output panels, on other panel types and on other routes;
  - read-time only, never persisted;
  - an undecodable kind is logged at WARN and served without `outputKind`, not marked removed (`PanelListUndecodableKindSpec`).
  The edit is limited to that one entry.
- Tasks 1.1-3.2a are ticked and match the work. 3.3 is open and deferred.
- No scope creep. No script, spec, workflow or `ci.yml` frontend-job change.
- Planning artifacts reflect the delivered state. design D7/D8 disclose the 20-minute headroom requirement as not met;
  that is carried to a Delivery follow-up escalation.
- workflow-state.md `CONSTRAINTS` is empty. The lane constraints file was obeyed in this review: no .env read, scratch
  kept in `.concertino/scratch/HEL-2074/`, no server, no browser.

Issues: none.

### Phase 2: Code Review — PASS

- Gates: no changed file matches `frontend/**` or `backend/**`, so the role's frontend and backend gates do not trigger.
  I ran these anyway:
  - `node scripts/e2e-shard.selftest.mjs`: 28 cases passed.
  - `npm run format:check`: clean.
  - `node scripts/check-openspec-hygiene.mjs`: clean.
  - `prettier --check` on CLAUDE.md and the change dir's markdown: clean.
- The TSV is generated data. It reproduces exactly from the artifacts, so there are no hand edits.
- evidence.md figures I checked:
  - Capacity arithmetic: 1981 / 1.975 / 60 + 3.8 = 20.5 min.
  - `profile.md` job wall for 48699523617 leg 8: 1487 s, confirmed against the GitHub jobs API (02:37:05 to 03:01:52).

Issues: none.

### Phase 3: UI Review — N/A

No `frontend/**`, `ApiRoutes.scala`, `schemas/**` or `openspec/specs/**` file changed. The CLAUDE.md edit is
documentation only.

### Overall: PASS

### Change Requests

None.

### Non-blocking Suggestions

- 3.3 (PR CI leg times against the 20.5-min prediction, with the 22.5-min bar and one rerun) still has to be done after
  the PR opens. So does the D8 follow-up escalation at Delivery.
- evidence.md says the rise in totals (+1,203 s on unchanged rows) comes from re-medianing over newer runs, without
  separating runner drift from spec changes. That is fine as disclosed. The PR CI sample will show whether the 20.5-min
  prediction holds.
