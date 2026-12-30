## Evaluation Report — EVAL_CYCLES=0 (evaluation-1.md)

Reviewed: `aaba594df6aa57c69a0b0e67d52456d6485a486d` against `a7b51de65f8130ca24cbd6ad9ef8124a9aba1b3a` (HEL-2328 and HEL-2329).

### Phase 1: Spec Review — PASS
Issues: none.

HEL-2328
- NaN, both infinities and `1e400` are read as null. Design D1 says what the user sees (an empty cell) and why.
- `SqlRowReader.read` has one caller, `SqlClaimedRead`, so preview, schema and run share the changed line. The new spec compares all three.
- The spec uses a real embedded PostgreSQL. Its log shows red on the old code: 10 cases, `Left("SQL execution failed")`.
- Long decimals were measured and left out with a reason (D3). `SqlReadShapesSpec` passes.

HEL-2329
- Reproduced: `TypeError` at `useSourcePreview.ts:125`.
- The other rows are shown and the null item is an empty row. A run counts it too; three guards pin that.

Scope: no new text, control, migration or browser test. `node_snapshots`, the run registry, `ci.yml` and the nightly workflow are untouched. Constraints C1 to C8 are honoured in the diff.

### Phase 2: Code Review — PASS
Issues: none.

Gates were not rerun, by the owner's one-run-per-code-version rule. I read the runner's logs for `ed8e5eb64`; each names its command and ends `exit status: 0`:

| Gate | Result in the log |
| --- | --- |
| lint | no warning |
| format | all files pass |
| build | built |
| test | 1451 (root) and 14689 (frontend) tests passed |
| backend-test | 17037 succeeded, 0 failed, 0 suites aborted, 27 cancelled |

- The backend log contains `SqlNonFiniteNumberSpec`, `SqlReadShapesSpec`, `PipelineRowJsonSpec` and the three null-item guards. The cancelled tests I listed are the suite's opt-in measurement tests, none of them from this change.
- `git diff ed8e5eb64 HEAD --name-only` gives only `concertino.config.json` and the change's `tasks.md`. No test or script file names that config. Prettier passes on both files (run now).
- Mutation logs show each new test failing when its fix is undone, or when null items are dropped or emptied.
- `JsNumber(v)` differs from the old expression only for non-finite values. The wire type `Record | null` makes the compiler ask for the null handling.

### Phase 3: UI Review — PASS
Issues: none.

Running app on port 7760, lane database, throwaway user. The browser client answered the preview request itself, so this look covers the page, not the backend's reply.

| Reply | Shown |
| --- | --- |
| `[{"id":1},null,{"id":3}]` | column `id`; cells `1`, `—`, `3` |
| `[null,{id,name},{id,name}]` | columns `id`, `name`; first row `—`, `—` |
| `[null,null]` | page stays usable, Reload works; an empty grid |
| `[]` | "Source returned no rows." |

Seen in dark and light at 1280 and 390 px. No sideways overflow at 390 (measured in light). No console error or warning on the source page. The 1440, 1100 and 768 widths were not looked at: no layout or style changed. The failed-request path is unchanged and was not exercised.

Screenshots, in `/home/matt/Development/helio/.concertino/runs/HEL-2328/evidence/.concertino/scratch/HEL-2328/`: `eval-1280-a.png` (dark), `eval-1280-light.png`, `eval-390-light.png`, `eval-390-dark.png`, `eval-390-dark-allnull.png`.

### Overall: PASS

### Change Requests
none

### Non-blocking Suggestions
- A preview of only null items shows a hairline under "Preview" and no words. A reply of plain values looks the same today, and before this change nulls crashed the page. Saying something there needs new text, which this ticket forbids; mention it to the driver.
- `connectors/README.md`: the edited "Preview columns" paragraph has a line of about 190 characters; rewrap it if the file is touched again.
- `changed-files.md` lists `workflow-state.md`, which is git-excluded and not in the diff.
