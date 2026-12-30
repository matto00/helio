## Evaluation Report — EVAL_CYCLES=1 (evaluation-3.md)

Reviewed commit: c0ea52ae15f07408a7b51c2a8ac97c3ed1a57b0c. Scope: 877ec3c5f, 29d4a303d and c0ea52ae1, on top of evaluation-2.

### Phase 1: Spec Review — PASS

- Change request 1 is done. `onClose` is guarded for the BigQuery and Snowflake forms only; the other kinds call it as on main. The
  original assertion in `EditSourceSettings.rowCapNotice.test.tsx` is back, and a SQL case is added to an existing test file.
- My probe again, through the real panel and store: a SQL form reopened during its save closes when the save ends. A BigQuery form
  reopened the same way stays open and shows the new query.
- Both suggestions are done: a failed read on a source without columns no longer speaks of old columns, and a reopened form shows a
  5xx's text, or says that it is not known whether the settings were saved.
- The corrections to D6a, the spec and `messages.md` match the code. They change nothing in owner decision 2: the button, its cost first
  and the single read stay as approved.
Issues: none.

### Phase 2: Code Review — PASS

- `run-gate.sh`: lint, format, test and build REUSED on this commit. `gate-run.sh`: REUSE for typecheck, openspec and test-rules; I ran
  schemas and tokens, exit 0. Nothing in `backend/`, `helio-mcp/` or `schemas/` changed since the backend groups passed on c1127db96.
- Spot check, run by me: 15 related frontend suites, 189 tests passed.
- The two red files are copies of the scratch output and fail for the stated reasons (2 of 76, 3 of 22).
- The full backend suite is still owed before the merge.
Issues: none.

### Phase 3: UI Review — PASS

No new look at the running app. The change is three texts in the notice that evaluation-2 checked in both themes at both widths; markup and
CSS are unchanged, and jest asserts each text through the real panel.

### The point left open

After a 5xx on a confirmed save whose form was closed and reopened, the form can show the old values. Confirmed: with a `503` it shows the old query
beside "Your edit was saved, but ...". It does not block:
- the text tells the truth, and the server's own ends with "Reload the source to see it.";
- the form sends touched controls only, so an old value goes back only if the user edits that control;
- it needs a rare answer (no room for a very wide column list, or a fault) and a form reopened meanwhile.

### Overall: PASS

### Non-blocking Suggestions

1. `columnReadsSlice.ts`, the `catch` in `saveAndReadColumns`: fetch the source list again when the answer was not a refusal. The untouched
   controls of a reopened form then show what was stored. One line, if the file is opened again before the merge.
