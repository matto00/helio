## Evaluation Report — EVAL_CYCLES=0 (evaluation-2.md)

Reviewed commit: 169e5cceced312c354c2136a98fe698a89aee0f9 (HEL-2312 and HEL-2314 together, on main 95c047047)

The code is sound. One thing must change before the CI run starts: condition 3 of the pass condition says "not longer" for
runs that contain no restore at all, so it cannot decide what the ticket asks. The fix is in measurements.md and the scratch tool, not in code.

### Phase 1: Spec Review — FAIL

Issues:

1. **Condition 3 (whole run not longer) passes when nothing was saved.** I ran `measure.mjs` on finished runs that have no
   restore: 14 of the 15 comparison runs and 52392002968. Condition 3 passed on all 15.

   | Run | Saved by `W`, runner min | Replay, s (negative = shorter) | Same replay, saving spread evenly, s |
   |---|---|---|---|
   | 52196669117 | -3.2 | -1 | 8 |
   | 52202642855 | -1.2 | -11 | 4 |
   | 52239446383 | -3.4 | -6 | 12 |
   | 52243676734 | -1.5 | -6 | 4 |
   | 52278792844 | -3.1 | -1 | 10 |
   | 52309336646 | -2.0 | -4 | 6 |
   | 52315408713 | -2.1 | -4 | 7 |
   | 52326580881 | 2.5 | -12 | -8 |
   | 52330782610 | -0.4 | -9 | 1 |
   | 52331027167 | -1.4 | -15 | 4 |
   | 52331126329 | -2.2 | -9 | 7 |
   | 52350585438 | -1.4 | -2 | 4 |
   | 52363287616 | -0.8 | -9 | not run |
   | 52368388159 | 1.6 | -14 | not run |
   | 52392002968 | -2.9 | -9 | not run |

   Thirteen of these runs lost time against the medians, and the replay still calls them shorter. With every group made another 5 s
   slower, 7 of the first 12 runs still passed. Likely cause: each group's own noise is added back to its duration, and the
   end of a run follows its slowest jobs, so added noise alone makes the "without" side longer. With the saving spread evenly
   over the groups, the sign was right in 12 of 12.
   Condition 2 does not have this fault: the no-restore runs gave -3.4 to +2.5 runner minutes, so 5 is outside their noise.

"Done when", line by line:

| Ticket | Line | State |
|---|---|---|
| 2312 | saving of at least 5 runner minutes | only the pull request's CI run (condition 2) |
| 2312 | whole run not longer | only the pull request's CI run (condition 3, after the change below) |
| 2312 | cache from other sources leads to a compile, with proof | met (never-old-code.md); that the restore works on the runner is shown only by CI (condition 1) |
| 2314 | cause confirmed by reproducing the install | met (bundle-install.txt: fails with the pull request's own files, passes with only the override removed) |
| 2314 | override and lock agree; removed if not needed; advisory cleared; security check passes | met locally; the `security` job itself runs in CI |
| 2314 | a check fails when they disagree | met; red on main's tree (red-main.txt), wired in `frontend` |
| 2314 | the npm bundle installs | met in a scratch copy of #1615 at 2eb51e7be, which is still its head. #1615 itself can only turn green after this merges |

### Phase 2: Code Review — PASS

Issues: none.

- **Merges:** nothing lost. Every file that main 95c047047 changed is identical here except e2e/README.md, where both sides are kept
  under the right headings. Every file of each branch is identical except the shared ones and the stated later edits; I read
  those diffs. ci.yml and package.json hold both tickets' lines. No conflict markers.
- **HEL-2314:** no lock file or audit configuration differs from main. The root lock still has `brace-expansion` 1.1.22 under `minimatch` 3.1.5
  and 5.0.13 elsewhere. I ran today's audits: audit-ci passes for all three directories, and the three production-only audits pass.
  `npm audit` for the root lists nothing. I re-ran `check:npm-lock` and its self-test with npm 10.9.8: both pass.
- **The new runbook sentence** is right: it now says when to add an override (no patched release inside the parent's range) instead
  of "Otherwise", and step 3 explains how to apply it.
- **measure.mjs** follows measurements.md for `W`, the 15 runs, the median per group name, the replay and the job-start figure. All group names
  match job names. One fault: it loops forever when a group has no `backend healthy` line (seen on 52354010874, group 15).
- **Gates:** `gate-run.sh check` answers REUSE on this code for the 11 checks I queried, including lint, format, both self-tests, npm-lock,
  ci-complete-needs, precommit parity, openspec and test-rules. The 20 records all have exit 0.
- The evaluation-1 findings on the composite action still hold: those files have not changed.

### Phase 3: UI Review — N/A

No trigger file differs from main.

### Overall: FAIL

### Change Requests

1. `evidence/measurements.md`, condition 3 (and `measure.mjs`): change the rule before the CI run starts, so that a run that saves nothing
   does not pass. Smallest fix: add back the same amount to every group (the summed saving divided by the number of groups)
   instead of each group's own difference. Write beside it what the no-restore runs give under the new rule. If you
   keep the per-group form, require the result to be below the lowest no-restore result (-15 s) instead of below 0.

### Non-blocking Suggestions

- `measure.mjs`: stop with a message when a group has no healthy line, instead of looping.
- measurements.md: record the no-restore range of condition 2 (-3.4 to +2.5 runner minutes) beside the 5-minute limit.
- The planned "19 s earlier" in proposal.md replaces measured start times with a fixed 60 s, so it may be too favourable for the same
  reason. I did not measure by how much.
