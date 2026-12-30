## Evaluation Report — EVAL_CYCLES=2 (evaluation-5.md)

Reviewed commit: 5ce76ed59d805261ba5eed0dfa4d309187744c84. Scope: 2e4f30bb5 to 5ce76ed59, and the requirement "The edit form of a billed source
can read its columns again" as a whole.

### Phase 1: Spec Review — PASS

Change request 1 of evaluation-4 is done. My probe again, through the real `SourceDetailPage` with every request failing: after a confirmed save and
after "Re-read columns" the form stays open, the typed query stays, and the page is not replaced.

The fallback (the server's answer replaces one source when only the list fetch failed):
- **Foreign source:** no. `updateSource.fulfilled` replaces by id and does nothing when the id has left the list. The answer comes from the owner's
  own `PATCH` or refresh. The session epoch stops a write after sign-out, for the list and for the fallback.
- **Stale source:** a refresh's answer is the row read back after its write, columns included, so it is newer than the page's copy. A `PATCH`'s answer
  holds what was saved; the service puts BigQuery's columns back on it. One narrow case remains, see below.
- **Normal list fetch:** it wins. The fallback is only in the `catch`.

The requirement against the code, clause by clause:

| Clause | Where | Holds |
| --- | --- | --- |
| First press sends nothing, cost per kind and mode | `rereadCost`, `ConfirmInline` | yes |
| One refresh with the saved settings; unsaved changes named and kept | `readColumns`, `form.unsaved`, `touched` | yes |
| New columns, "read" or "none found", untouched controls follow | `reloadSources`, `found`, `useEditSourceSettings` | yes, now also without a list |
| A failure says why; "old columns stay" only when there are some | `ColumnReadNotice` | yes |
| A `5xx`'s text, or "not known", in a reopened form | `saveUnknown` | yes |
| One read at a time over the three controls, also after reopening | `begin`, `running` | yes |
| A reopened form says how the read ended | `useColumnReadState` | yes |
| No sample or preview dropped by a re-read; no button on other kinds | only a save drops them; `warehouse &&` | yes |

D6a describes the fallback as built.
Issues: none.

### Phase 2: Code Review — PASS

- Full backend suite on e27846f9b: exit 0, 17,024 tests passed, 0 failed, 27 canceled, 1,609 suites (`full-suite.txt`). `git diff` shows no change in
  `backend/`, `schemas/`, `shared-test-fixtures/` or `helio-mcp/` since. run-gate marks the log "not reusable" because frontend commits were made
  while it ran; no backend file was among them.
- Reused on this commit: lint, format, test, build, typecheck, schemas, openspec, test-rules. I ran tokens: exit 0.
- Spot check, run by me: 20 related frontend suites, 261 tests passed.
- The red files are red for the stated reasons: the form is gone in 2 of 24, the list holds old values in 4 of 7. Each of the four recorded faults fails
  the test it is meant for. `columnReadsSlice.test.ts` uses the real store and the real config-edit service.
- The corrected mocks now have the shape of the real answer.
Issues: none.

### Phase 3: UI Review — PASS

No markup, style or text changed since the look in evaluation-2; the lost connection was checked through the real page in jest.

### Overall: PASS

### Non-blocking Suggestions

None that needs work. Known remainder: if the user renames the source while a confirmed Snowflake save is still reading, and then both the refresh and the
list fetch fail, the page shows the old name until the next list fetch. The stored name is right.
