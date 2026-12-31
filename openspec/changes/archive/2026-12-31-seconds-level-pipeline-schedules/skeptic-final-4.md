## Skeptic Report — final gate (round 0, skeptic-final-4.md)

Reviewed `996d2f5dd0810ded713273597abb874b7d4b518b`. `skeptic-final-3.md` confirmed the whole change at `674e78804`; this round judges what came after it.

### What changed since `674e78804`

One code file: `frontend/src/features/panels/ui/PanelLiveBadge.css`, one added selector and its comment. The other three files are this change's `changed-files.md`, `evaluation-7.md` and `skeptic-final-3.md`. `origin/main` has no commit
that the branch lacks. So the earlier tracing of the acceptance criteria and the owner's decisions (`skeptic-final-2.md`, `skeptic-final-3.md`) still holds, and I did not repeat it.

### The fix

`.story-card__member-head > .panel-live-badge` now shares the `margin-right: auto` of the ordinary phone header. The row spreads its children, so this puts the free space after the badge. No other rule sets that margin on the row's badge.
The row exists in two places: the phone's grouped card, and the share view, which has no badge.

On the running app (lane database, a 5-second schedule), positions in px from the row's left edge. Dark and light are the same:

| Grouped card | Label | Badge | Info button |
|---|---|---|---|
| 390 px, short label (row 160) | 0–52 | 60–112 | 136–160 |
| 390 px, label over 3 lines (row 160) | 0–68 | 76–128 | 136–160 |
| 390 px, table without a label (row 336) | none | 8–60 | 312–336 |
| 320 px, short and long label (row 266) | 0–52, 0–163 | 60–112, 171–223 | 242–266 |
| 320 px, table without a label (row 266) | none | 8–60 | 242–266 |

- The table's badge was in the middle of the row in `skeptic-final-3.md` (x = 157); now it is at the start. The gap between label and badge is the row's normal 8 px.
- Not affected: the grouped card at 1280 px, where the badge is at the start of its own line, the ordinary phone cards at 320 and 390 px, and the grid cards at 1280 px. I looked at each in both themes.
- No sideways scroll and no console errors in the grouped card at the three sizes. By eye the row reads as label, badge, then info button at the end, in both themes.

One case of my first probe timed out. The probe signed in anew for every case, and the app refuses password sign-ins after a few in a minute (I saw `401` five times, then `429`). With one sign-in, all six ordinary-card cases passed.

### Gates

Records on this code version (`91a6dd8c`); I read each log's end, and each file's checksum matches its record.

| Gate | Result | Source |
|---|---|---|
| jest `features/panels` | 3,938 passed | `badge-jest-panels` |
| lint, format, build, tokens | pass | `badge-lint`, `badge-format`, `eval7-build`, `eval7-tokens` |
| Full suites | not repeated: no script, test or backend file changed | results of `674e78804` in `skeptic-final-3.md` |

My own check was the app probe above. These scripts have no `run-gate.sh`, so there is no script-chosen spot check. No test covers this position: jest cannot see layout, and a browser test for one margin is not worth its time.

### Verdict: CONFIRM

### Non-blocking notes

- The note in `skeptic-final-2.md` about the "Live" badge at exactly 1 minute still holds. Nothing new.

Screenshots:

- `/home/matt/Development/helio/.concertino/runs/HEL-2258/evidence/openspec/changes/seconds-level-pipeline-schedules/evidence/skf4-grouped-390-dark.png`
- `/home/matt/Development/helio/.concertino/runs/HEL-2258/evidence/openspec/changes/seconds-level-pipeline-schedules/evidence/skf4-grouped-320-light.png`

### Clean-up

Servers stopped, both ports free. The 1 account I created is deleted with its rows (the 1 remaining user was there before). There is no `fixtures.sh` here, so its id is in
`/home/matt/Development/helio/.concertino/scratch/HEL-2258/skf4/created-users.txt`.
