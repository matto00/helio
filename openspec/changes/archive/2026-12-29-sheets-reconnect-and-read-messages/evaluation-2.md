## Evaluation Report — EVAL_CYCLES=1 (evaluation-2.md)

Reviewed commit `5b5fdf771bff7671184a71cd44cc15747400efb9` (code of `795641b84`) against `33a35a7f8`, the commit of evaluation-1. Google and Twitch were not called.

### Phase 1: Spec Review — PASS

Issues: none. Outside `openspec/` only four files changed: `SourceDetailPanel.tsx`, `ConnectedAccountRow.tsx` and their two test files. No backend file changed, so the
findings of evaluation-1 on the routes, texts, logs and the check after a `401` stand.

### Phase 2: Code Review — PASS

- **Change Request 1: met.** Both notices are keyed `grant-<source id>`. No other siblings under that parent can share a key: the edit form and the webhook section never appear together.
- **The new jest test is red without the fix.** `red-run/edit-form-key.txt` is byte-identical to the runner's log, made at `33a35a7f8` (the code before the fix) with the committed test. It fails on
  the closed form (`Expected length: 0, Received length: 1`), with React's same-key error, and the other 18 tests pass. I read this log; I did not redo the mutation.
- **Change Request 2: met.** Each row is `role="group"` named after its provider. The test finds the button inside the "Google Sheets" group. No Twitch expectation was edited.
- **Gates.** `gate-run.sh check` answers REUSE for lint, typecheck, format, OpenSpec, build, the whole frontend jest suite (14,379 passed) and the 65 browser spec files (320 passed). Those
  include the seven tests that failed last time. My own run: `SourceDetailPanel.test.tsx`, 19 passed (`gate-records/jest-detail-*.txt`).

Issues: none.

### Phase 3: UI Review — PASS

A Google Sheets source without a grant, so with the notice shown; "Edit settings" clicked four times, in both themes at 1280 and 390 px
(`runs/HEL-2293/evidence/r2-edit-form-probe.txt`). In all four: one form when open, none when closed, one notice throughout, no horizontal overflow and no React error.
Screenshots in `/home/matt/Development/helio/.concertino/runs/HEL-2293/evidence/screenshots/`: `r2-edit-open-<light|dark>-<1280|390>.png` and `r2-edit-closed-<light|dark>-<1280|390>.png`.

### Overall: PASS

### Non-blocking Suggestions

1. **With the form open, the notice touches the form's Save and Cancel buttons: there is no space between them** (`r2-edit-open-*`). The duplicated forms hid this last time. No mechanical rule of
   `DESIGN.md` covers it, so it does not fail this gate, but it comes from this change and I recommend fixing it before the final review. One rule in `GrantConnectionNotice.css` does it:
   `.edit-source-settings + .grant-connection:not(:empty) { margin-top: var(--space-4); }`. It changes nothing while the form is closed or for Twitch, which has no edit form.
2. `executor-report.md` still lists the two "Disconnect" buttons as a follow-up idea. That is now fixed; drop the line.

### Housekeeping

Both servers were stopped, the temporary browser spec was removed, and its four users were deleted from `helio_hel2293`. Nothing was written to the shared database.
