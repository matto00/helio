## Evaluation Report — EVAL_CYCLES=2 (evaluation-4.md)

Reviewed `1eb09add0c3688c4be1fc79ff0b902d3c15b79eb` against main `54ae81e3b`: the changes since `f6900d653`, on top of the full review in `evaluation-3.md`.

### Phase 1: Spec Review — PASS

Issues: none. All four change requests are done, and D10, D18 and the specs say what the code does.

1. **Narrow title: fixed.** On a 145 px card the title is 3x36 with and without the badge. The dot sits in the card's padding, level with the first line, in both themes.
2. **Flicker: gone.** 17 s each as owner (1280 px dark and light, 390 px dark) and viewer (1280 px dark, 390 px light): no busy state, no layout shift, "Load more" unchanged.
3. **Loaded rows stay.** See Phase 3.
4. **Watching: the text now says dashboards only**, which is what the code does.

### Phase 2: Code Review — PASS

Issues: none that block.

| Gate | Result | Source |
|---|---|---|
| backend: Output, public, joint read, node snapshot and ask specs | 525 passed, 0 failed, 1 cancelled | record `be-eval3` (executor, this commit); log read |
| frontend jest: panels, dashboards, pipelines, services, app, shared | 10,271 passed | record `fe-eval3` (executor, this commit); log read |
| lint, typecheck, format, schemas, scala-quality, openspec, build | pass | record `static-eval3` (executor, this commit); log read |
| test-rules, tokens | pass | run by me |
| browser: `hel2034-panel-header-box.spec.ts` | 2 passed | run by me |

The full backend suite passed on `f6900d653`; as instructed it was not run again on this commit.

**The `version` field**
- An anonymous visitor gets 16 hex characters that change when the rows change. That tells nothing the rows in the same answer do not. One small exception is in the suggestions.
- It is the same for filtered and unfiltered reads and for every page of one saved table. A read that a write overtook gets a one-off value.
- Both schemas, the contract skill and the spec agree with the answers I saw. helio-mcp passes the answer through as it is, so its tool needs no change.

**The rows window**
- The red run shows the new tests for calm refreshes, the "Load more" offset and one run's rows failing before the fix.
- "Load more" pressed during a run replaces that run's refresh, then checks `version` and `total`, and reads everything again if a run saved in between.

### Phase 3: UI Review — PASS

Issues: none. A 500-row table with a run every 5 s. Every run gave all rows one new number, so rows of two runs together would show two numbers.

| | owner, 1280 and 390 px | viewer, 1280 px |
|---|---|---|
| 400 rows loaded, scrolled down, runs for 16 s (viewer 36 s) | same rows, height and scroll position | same |
| fast presses of "Load more" while runs arrive | all 500 rows, none repeated | same |
| sorted, one more press, then runs | order, 250 rows and scroll position kept | sort not retried on its own; the owner's saved sort was kept |
| looks that showed two runs' numbers | 0 | 0 |

- *A refresh a person starts* still disables the button and shows the spinner (owner and viewer, on a line slowed by 2.5 s).
- *A run's refresh on that slow line* shows a spinner after about 1 s. The button stays enabled and keeps the focus.
- *Public page*, 1280 px light and 390 px dark: no badge, no `live` in any answer, only `version` is new in the rows answers, no errors.
- No failed requests, page errors or "Updates delayed" in any of these runs.

**The cost note: acceptable.** "Load more" adds 50 rows, so a panel reaches 1,000 rows after 16 presses, not four. Thirty such panels take 480 presses, and the loaded rows are gone after a page reload.
The result is a visible "Updates delayed" notice, not wrong rows. A viewer meets a limit earlier, because the reads there are single requests (120 a minute): by my arithmetic, about 6 panels
with 1,000 rows each at the 15 s poll. That is rare enough too.

### Overall: PASS

### Non-blocking Suggestions

- `NodeSnapshotVersions.name`: for a table last saved before V178 there is no version, so the digest covers only the row id, a number from a sequence shared by everyone. Someone could find that number by
  trying them all, which is what the comment says the digest prevents. It gives away only roughly how many rows have ever been saved, and ends with the table's next run that changes something. Answering no `version` in that case closes it.
- `design.md` D18 could name the 16 presses and the viewer's limit.
- On the public page at 390 px the bar chart is cut to its axis ("0" and the labels). This change does not touch that page's layout.

Clean-up: my servers are stopped and the 3 accounts I created are deleted with their rows (1 user, 0 pipelines, 0 schedules left). This lane's pinned scripts have no `fixtures.sh`, so I kept the exact ids in the
lane scratch (`eval4/created-users.txt`). Full backend suites run by me: none.
