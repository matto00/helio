## Evaluation Report — EVAL_CYCLES=0 (evaluation-1.md)

Reviewed commit: abb07bab4d29a3d9b98c6170b2641bf23feb358b

### Phase 1: Spec Review — PASS

Issues: none.

- "Measure, then decide": evidence/ holds the figures. I recomputed the threshold claim from the scratch tables
  (`counts.tsv` joined with `compile-jobs.tsv`): over 32 pushes, at most 15 changed files gave 2 to 28 s, 20 or more gave
  29 to 66 s, as design.md D2 says. The mean savings, "26 of 62", "11 of 32", "10 of 62 slower", "55 s longer" and the
  sensitivity table match `wall.txt` and `sensitivity.txt`.
- "At least 5 runner minutes, whole run not longer": only an estimate so far. The pull request's own run decides it before merge.
- "Never old code, and a test proves it": met by a recorded real-backend run, not a permanent sbt test. design.md says so
  openly, and the owner's test rules support it. The parts this change adds (decide, check, wiring) have a permanent self-test.
- C1 to C3 hold: no permission, group count, test removal or product code in the diff; no step saves the entry.

### Phase 2: Code Review — PASS

Issues: none.

Gates: `gate-run.sh check` answers REUSE at this commit for lint, format:check, selftest:ci-e2e-compile-cache and
selftest:e2e-backend-lane; logs read. The logs of ci-main-reuse (131 passed), ci-complete-needs, ci-sbt-guard and
precommit-ci-parity were read too, all green. I re-ran the new self-test myself (all passed) and ran check:openspec,
check:spec-structure, check:test-rules and check:dependabot (all exit 0). No frontend or backend source changed.

Composite action, branch by branch (action.yml, plus the source of actions/cache v6, actions/toolkit and actions/runner):

| Branch | What happens |
|---|---|
| caches-only | decide, restore and check are all skipped; the backend steps were skipped already |
| decide says no | `restore=false` is written; restore and check are skipped; the backend starts as today |
| restore misses | the action returns without `cache-matched-key`; the step succeeds; check gets an empty key, finds no target/out, says "nothing arrived" |
| unpack fails or is cut short | the toolkit catches the error, warns and returns undefined, so again an empty key with a successful step; target/out exists, so both paths are deleted with a warning |
| restore step fails | the runner applies `continue-on-error` to composite steps, so later steps run and `outcome` stays `failure`; check deletes or says nothing arrived |
| exact or prefix hit | the restore-only action sets `cache-matched-key` for both |

Can decide or check fail the job, or delete too much?

- decide: a git failure becomes `restore=false`, exit 0. Probe: a depth-2 clone of a real merge commit whose base had moved by 21 files
  counted only the pull request's 2 files.
- check deletes two fixed paths and nothing else, and refuses outside CI unless both roots are given. A looping link counts as
  dangling (probed; exit 0). It fails the job only if `rm` or `find` fails, and stopping there is right, since half-deleted
  output must not be compiled on.
- An incomplete restore also deletes the sbt disk cache that setup-sbt restored to the same folder. That costs time only.

The count line: I ran `e2e-backend.sh wait` over the seven real CI backend logs in the lane's scratch folder that reached the fork. It printed the
number of main sources that sbt logged each time (1046 to 1119) and left out the build definition. So it works on the runner's real paths and
colours, not only on fixtures.

Evidence: the red runs, the 11 faults and the raw sbt output support never-old-code.md. The controls are real: old values are shown in the
restored classes before the compile. Case (d) shows an incomplete restore with no dangling link, which only the empty key reveals.

Can the pull request's run settle the pass condition from its logs?

- Condition 1 (restored, 0 compiled): yes. Every passing group prints the decision, the restored key and the count.
- Condition 2 (5 runner minutes): yes. The step markers and the `backend healthy` line carry timestamps, and `W` starts at the decide step, so
  the restore's cost is counted.
- Condition 3 (whole run not longer): decidable, but it needs job start and end times from the jobs API and a choice of comparison
  runs that is not fixed yet. See the first suggestion.

### Phase 3: UI Review — N/A

No trigger file changed.

### Overall: PASS

### Non-blocking Suggestions

- Before the pull request's run starts, write in measurements.md which runs it is compared with and which statistic is used for conditions
  2 and 3 (for example the medians of named runs with the same job set). The expected whole-run gain is about 20 to 39 s, which is
  small beside normal variation, so choosing the runs afterwards could decide the answer.
- setup-sbt's disk cache key changes weekly as well as with the build definition (its key holds a week date). The design's first risk
  could say so: at each new key a group could, if it finishes first, save the restored content too. `backend-compile` normally
  finishes first, so this stays unlikely and is never unsafe.
