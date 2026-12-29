## Evaluation Report — EVAL_CYCLES=2 (evaluation-5.md)

Reviewed commit `4bf98518002b452541ef3fe630efe14592411d66` (code of `4a3b0bdb6`) against `835d52135`, the commit of evaluation-4. The live base is still `bb2a5dafc`. Google and
Twitch were not called.

### Phase 1: Spec Review — PASS

Issues: none. The case evaluation-4 found is closed. Outside `openspec/` only `GoogleSheetsConnectionNotice.tsx`, its test, `GrantConnectionNotice.tsx` and
`GoogleSheetsSourceFlowSpec.scala` changed. All other findings of the earlier rounds stand.

### Phase 2: Code Review — PASS

- **Change request: met.** `GoogleSheetsConnectionNotice` listens from the page's mount and hands its last failure to the notice as a starting value. The state is the component's own and the component is
  keyed by source, so it ends with the page and can't reach another source. Twitch passes nothing and behaves as before.
- **Red first.** `red-run/list-late.txt` is byte-identical to the runner's log: only the new test fails, for lack of the Reconnect button. The two tests that a failure is forgotten were green from the start, as guards;
  `mutation-14` (a cleared failure ignored) turns both red.
- **Patience.** `GoogleSheetsSourceFlowSpec` now waits up to 10 s.
- **Gates.** Reusable for this code: lint, typecheck, format, Scala quality, OpenSpec, build. The logs also show the whole frontend jest suite (14,384 passed), the flow spec (12) and 36 browser tests. My own run:
  the two notice suites, 36 passed (`eval5-jest`).

Issues: none.

### Phase 3: UI Review — PASS

The running app with two Google Sheets sources, a stored grant and the Connector list held back 3 s (`runs/HEL-2293/evidence/r5-eval-look.txt`):

| Case | Reconnect shown |
| --- | --- |
| Preview of A fails before the list, then the list arrives | no before, **yes after** |
| Then opening B, and going back to A without a new preview | no, no |
| Preview of A fails, a second one works, then the list arrives | no |
| Preview of A fails, the user opens B, then the list arrives | no |
| The user opens B, and A's failure arrives there | no |
| B's own preview fails | yes |

Clearing by a settings save before the list has loaded is covered by the jest test; I did not repeat it in the browser. Screenshot:
`/home/matt/Development/helio/.concertino/runs/HEL-2293/evidence/screenshots/r5-late-list.png`.

### Overall: PASS

### Non-blocking Suggestions

None.

### Housekeeping

Both servers were stopped, the temporary browser spec was removed, and its user was deleted from `helio_hel2293`. Nothing was written to the shared database.
