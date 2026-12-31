## Skeptic Report — final gate (round 0, skeptic-final-3.md)

Reviewed `674e78804c13a3576b086c6198850e5db2680705`. Base: main `1ca8d3fcd` (v0.10.9), still the head of `origin/main` when I finished.
`skeptic-final-2.md` confirmed `bdaff68a9`. Since then: the merge `6a98985fd`, one text in `design.md`, and two reports.

### The merge

| Check | Result |
|---|---|
| Hand edits or conflicts | None: `git show --cc` of the merge is empty. |
| Our change before and after | The diff against main is the same lines before (`54ae81e3b..bdaff68a9`) and after (`1ca8d3fcd..HEAD`), change folder left out. |
| Files both sides touch | Only the API contract skill; main's one-line edit and ours are in different entries. |
| Migration number | V179 is free: no remote branch has a V179 or higher. |
| New text in `design.md` | True: v0.10.9 is main's head and contains HEL-2276. |

### Where the security fix meets this change

- **Same-hash names.** The fix bounds collections keyed by names a caller chooses. I went through every set, map and `distinct` this change adds to the backend. None is built from unchecked caller names: the ids come from the
  database, or they are judged after the ownership check and the existing name checks (draft save).
- **Layout and import bounds.** No code file is shared. On the app: a board of two panels on a live pipeline exports and imports (`201`), and the imported board follows the pipeline.
- **Read-only SQL check.** It runs before a live run sends anything, as for every run. Evaluation 6 tried a stored query that only the new check refuses; I did not repeat it. I could not add a live run against a real SQL database:
  the lane app refuses `localhost` as a SQL host. That path is unchanged by the merge.

### On the running app

Lane database, one backend, owner account, 5-second schedule, imported board open in a browser. For each change of the source I also moved the panels with a layout write. Time until both panels showed the new number:

| View | Times | Layout writes |
|---|---|---|
| 1280 px, light | 3.1, 4.9, 4.9, 5.0 s | 4 of 4 accepted |
| 390 px, dark | 4.0, 5.0, 4.9, 4.9 s | 4 of 4 accepted |

Within the 10-second line. No console errors, no refused requests. The other criteria and the owner's decisions rest on code that has not changed since `skeptic-final-2.md`, which traces them; the full suite passed again on the merged tree.

### Gates

All records have the code key of this commit (`16e5bef2`).

| Gate | Result | Source |
|---|---|---|
| `npm test` (root and frontend) | 1,452 and 14,733 passed, 0 failed | run by me, record `skeptic3-npm-test`. The merge updates `glob`, which jest uses, and nobody had run the whole suite on it. Installed: 15.0.20 in both places, as locked |
| `sbt testFull` | 17,225 passed, 0 failed, 27 cancelled (the same 27 as before the merge) | record `backend-full`; log read and its checksum matches |
| lint, format, types, build, schemas, scala-quality, test-rules, tokens, openspec | pass | records `eval6-*`; exit codes and log ends read |

These scripts have no `run-gate.sh`; `gate-run.sh` was used, as the brief says. `helio-mcp` is not touched by the merge.

### Verdict: CONFIRM

### Non-blocking notes

1. **On a phone, the "Live" badge of a grouped card stands in the middle of the row.** Two adjacent panels with the same title are drawn as one group. At 390 px each member's badge is at x = 157 in a 336 px row, not at the left as on the
   desktop (screenshots below). Panels with their own titles are right. Cause: `.story-card__member-head` spreads its children, and `PanelLiveBadge.css` has the `margin-right: auto` rule for the ordinary phone header only.
   Fix: add `.story-card__member-head > .panel-live-badge` to that rule. Older than the merge and missed by the earlier reviews. It is readable and works, so it does not block, but it is one selector and belongs in this PR.
2. The note in `skeptic-final-2.md` about the "Live" badge at exactly 1 minute still holds.

- `/home/matt/Development/helio/.concertino/runs/HEL-2258/evidence/openspec/changes/seconds-level-pipeline-schedules/evidence/skf3-board-d-light.png`
- `/home/matt/Development/helio/.concertino/runs/HEL-2258/evidence/openspec/changes/seconds-level-pipeline-schedules/evidence/skf3-board-p-dark.png`

### Clean-up

Servers stopped, both ports free. The 1 account I created is deleted with its rows (0 pipelines, schedules, sources, dashboards and saved rows left; the 1 remaining user was there before). There is no `fixtures.sh` here, so its id is in
`/home/matt/Development/helio/.concertino/scratch/HEL-2258/skf3/created-users.txt`. Full backend suites run by me: none.
