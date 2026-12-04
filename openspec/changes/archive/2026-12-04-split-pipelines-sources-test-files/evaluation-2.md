## Evaluation Report — Cycle 2 (evaluation-2.md)

**Reviewed head:** 2a5a22d616050b626b9a0a398d0482f500810b9c.

**Review base:** the live-resolved base is 1cb6090c421e7accbe2e692c56da0d83cb1fe464 (origin/main, merged in by 9676476ce).

**New since cycle 1 (6eb42b72a):**
- 268d8b2a5: the CR1/CR2 fixes.
- 9676476ce: the merge of origin/main.
- 2a5a22d61: the weights refresh plus evidence.

Phase 3 is N/A: there is no UI change.

### Phase 1: Spec Review — PASS

**CR1 (cycle 1): fixed.** `PipelineCreateTransactionalSupport.scala:79-80` now cites "the six POST/PATCH tests in
PipelineStepRoutesJoinUnionLookupSpec.scala and PipelineStepRoutesReorderSpec.scala". That is accurate: five tests are in
JoinUnionLookupSpec and one is at ReorderSpec:43. The change is comment-only. The line is now 155 characters, but the repo has no
scalafmt config and no line-length rule, and check:scala-quality is clean. `name-references.txt` was updated to match.

**CR2 (cycle 1): fixed.**
- `split-method.txt` now describes both dynamic loops and the arithmetic 493 - 4 + 13 = 502.
- `c4-fresh-db-record.txt` now says the 4 reference-kind loop tests begin with `cleanDb()` and only the 9 SQL-guard tests do not.
- `baseline-shape.txt` has a matching wording fix.
- One stray line, "EOF-NOTE: ...", was dropped from `baseline-procedure.txt`. It had pointed at `baseline-outcomes-sha256.txt`, which
  is still committed. Harmless.

**Merge from main (D9/C10): verified to touch only frontend and archive files.**
- `git diff --name-only 268d8b2a5 9676476ce` lists only `frontend/**` (56 files) and `openspec/changes/archive/**` (46 files).
- Zero branch-owned paths changed. The merge introduced no difference against main outside those paths.
- `test-suite-weights.tsv` did not change on main between 1dcda84e7 and 1cb6090c4, so there was no weights conflict to union.

**The 29 classes are unchanged since cycle 1.** `git diff 6eb42b72a HEAD -- backend scripts openspec/specs .github` shows only the weights
file and the CR1 comment. So my cycle-1 verbatim proof and my fresh 502-test affected run still apply to this head.

**Constraints:** C1-C10 are honoured.

**Epic id:** zero hits in `git diff base...HEAD`, in the commit messages since 1dcda84e7, and in the PR title, body and comments.

### Phase 2: Code Review — PASS

**Weights, recomputed independently (D6/C5).**
- Source: my own download of the four `backend-junit-reports-shard-N` artifacts of CI run 47403093842. That run is attempt 1, event
  pull_request, head 9676476ce, conclusion success.
- Job windows from `gh run view`: backend (0) 18:57:23-19:04:17, (1) 18:57:23-19:05:12, (2) 18:57:24-19:04:29, (3) 18:57:23-19:07:58.
- Freshness: a report counts only if its suite timestamp falls inside its own shard's job window. Of 3,720 report files, 990 are fresh
  (one per suite, none duplicated) and 2,730 are stale restored reports. These counts equal the executor's.
- Formula: value = fresh JUnit `time` + max(1.0, the per-class setup in `evidence/per-class-setup-times.txt`).
- Result: all 29 rows recompute exactly to the committed `test-suite-weights.tsv` values (29 OK, 0 BAD). Each suite has exactly one fresh
  report. Examples:
  - DataSourceRoutesRowEditSpec: 7.309 + 1.6 = 8.909
  - PipelineRunRoutesEventsAlertsSpec: 2.171 + 1.9 = 4.071
  - PipelineAnalyzeProposalRoutesValidationSpec: 0.127 + max(1.0, 1.6) = 1.727
- `evidence/ci-weights-refresh.txt`: all 29 rows equal the tsv.
- Scope of the tsv diff against main: 29 `+` rows, 8 `-` rows (the eight original names; the three reused names are re-priced), and two
  appended `#` comments. No other row changed.

**JUnit full-name multiset.**
- The 990 fresh reports hold 11,758 testcases with 0 failures or errors.
- That multiset equals committed `baseline-full-names.txt` exactly (0 missing, 0 extra).
- It also equals the executor's local base-tree XML (`xml/base-s*`).

**Leg times (`evidence/ci-leg-times.txt`).** Recomputed from `gh api .../runs/47403093842/jobs`, step "Compile and test":
backend (0) 18:58:02-19:04:06 = 364 s, (1) 18:57:53-19:04:58 = 425 s, (2) 18:58:14-19:04:18 = 364 s, (3) 18:58:45-19:07:42 = 537 s.
All four match and all are <= 560 s. Leg 3 has 23 s of headroom.

**Line counts.**
- `git ls-files 'backend/src/test/**.scala' | xargs wc -l` over 400 at the head is empty, matching `over-400-final.txt`.
- No touched source file is over 400 lines. The only file over 400 is the data file `test-suite-weights.tsv` (950 lines).

**Guards (fresh at the head):** check:scala-quality is clean (375 soft warnings, pre-existing). check:test-temp-dir-hygiene and
check:openspec are clean.

**CI run 47408538037** (head 2a5a22d61, the weights push) was still in progress at review time. It is not part of this verdict; the
orchestrator records it at Delivery.

### Phase 3: UI Review — N/A

### Overall: PASS

### Non-blocking Suggestions
- The first-pass `#` comment in `test-suite-weights.tsv` still says "refreshed from the PR's CI run at delivery". The refresh comment
  directly below now records that this happened, so the first-pass line could be dropped or reworded. Cosmetic.
- The merge commit message is git's default ("Merge remote-tracking branch 'origin/main' ..."), without the HEL-1977 prefix. 4e did the
  same, and the squash merge discards it.
- The follow-up triage candidates from evaluation-1 still stand. All are pre-existing and left verbatim per C7:
  - the stale `testOnly *OutputRoutesSpec` example at `OutputRoutesSortFilterSpec.scala:267`
  - the missing "triad" comment cited by `PipelineCapabilitiesRoutesSpec.scala:42/45/52`
  - the inline `java.awt` FQN at `PipelineRunRoutesSupport.scala:147`
- Scratch: my CI artifact download dir (`eval2-ci`) was deleted after the counts were recorded. `eval2-fresh-names.txt` (sorted fresh
  names) remains in `.concertino/scratch/HEL-1977/`.
