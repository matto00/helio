## Skeptic Report — final gate (round 0, skeptic-final-5.md)

Reviewed `ad8f076c170b044ad3d716edc2bcd7c0eca9c2a5`. `skeptic-final-4.md` confirmed the whole change at `996d2f5dd`; this round judges what came after it. `origin/main` is still `1ca8d3fcd`, the parent of the squash.

### The squash and the archive

- `996d2f5dd` against `1665ed815`: only `changed-files.md` and `skeptic-final-4.md` differ. All code is the reviewed code.
- `1665ed815` against `aac48cb87`: the change folder moved with no content change, and 17 specs under `openspec/specs` changed. Nothing else.
- After that: the two fixes below (four files), `changed-files.md` and `evaluation-8.md`.

So the earlier tracing of the acceptance criteria and the owner's decisions still holds, and I did not repeat it.

### The archived specs

I compared the specs by script with the change's own spec files and with main, for all 17:

- Every requirement of the change is in the main spec, word for word.
- Every requirement the change does not name is the same as on main. None is lost and none was added.
- No scenario title of a changed requirement is lost.

I also read the merged text. The new spec `live-pipeline-schedules` has a real purpose text and 8 requirements.

### `216499ecc`: the node-root guard

- The removed exemption named a delete that no longer exists. The guard's rules and its list of files are unchanged, and no exemption was added, so it is stricter than before.
- The file the write moved to, `NodeSnapshotOverwriteOps.scala`, is on the guard's list.
- The new comment is true. The write takes its filter from `nodeFilterFragment`. A call with neither a step nor a root keeps nothing (`keptBelow` = 0) and inserts all rows. `replaceForOutputs` writes nothing for such a call, and no
  production code calls the other two ways in (`overwriteRows`, `overwriteRowsWith`).
- The selftest keeps its cases. The widened-arm case now aims at the function that holds the arm. I ran the guard and its selftest: both pass.

### `7d11fcd87`: the badge and its browser test

- The CI log shows one cause for the failed browser leg: both `hel1822` tests, on the badge count.
- The count now follows the shared fixture. That cannot hide a lost badge, because Manual, Auto-run and Live must each be found exactly once. All auto-run checks and floors are still there.
- The test sees the fault: without the fill both themes failed at 1.0 against 1.1 (`red1822.log`). With it, 2 passed.
- By eye, in both themes: Live is easy to tell from the other four kinds. It shares the green tint of the "Succeeded" chip, but its full outline and neutral text keep them apart. It uses existing tokens only.

I measured the badge myself, from the pixels of the screenshots:

| Live badge | Light | Dark | Floor |
|---|---|---|---|
| Fill against the row | 1.17 | 1.28 | 1.10 |
| Text on the fill | 12.2 | 12.5 | 4.5 |
| Outline against the row | 5.4 | 8.2 | - |

These agree with `evaluation-8.md` (1.16 and 1.27; 12.2 and 12.5). The screenshots are the evaluator's; I started no servers, because the only visual change is this one badge and both pictures show it.

### Gates

CI's `hygiene` job stopped at the node-root guard, so its later steps never ran there. `evaluation-8.md` left some selftests out because the change touches none of those scripts. That reason is weak: the node-root selftest reads real
source files, and this change did break it. So I ran them.

| Gate | Result | Source |
|---|---|---|
| 47 steps of the `hygiene` job, the left-out selftests included | all pass | run by me; logs in the lane scratch, `skf5/` |
| node-root guard and selftest | pass | run by me |
| node-root guard for TypeScript and its selftest | pass | records `nre-ts`, `nre-ts-selftest` on `216499ecc` |
| `hel1822` browser test | 2 passed | record `eval8-badge-e2e`; log read, checksum matches |
| lint, format | pass | records `e2e-lint`, `e2e-format` on `7d11fcd87` |
| jest | 1,452 and 14,733 passed | commit hook log of `7d11fcd87` |

Not run here: five `hygiene` steps that need Docker, system packages or their own backend (`docker-*`, `e2e-apt-deps`, `e2e-backend-lane`). The new CI run covers them. These scripts have no `run-gate.sh`, so there is no script-chosen spot
check.

### Verdict: CONFIRM

### Non-blocking notes

- CI has not run on this commit yet; the PR still points at `aac48cb87`. The merge needs a green run on the final commit, with `hygiene` complete.
- The note in `skeptic-final-2.md` about the "Live" badge at exactly 1 minute still holds.

Screenshots: `/home/matt/Development/helio/.concertino/runs/HEL-2258/evidence/eval8/all-d-light.png` and `all-d-dark.png`.

### Clean-up

I started no servers and created no rows. Both ports are free.
