## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed at HEAD 240cfaa848dabe077eb39c7e36338f8ba74897d5 (equal to origin/main after a fetch; the change directory is untracked).

### What I verified (with evidence)
- **The gap is real.** `EditSourceSettings.tsx` `send()` branches on `result.fetchError` and otherwise calls `onClose()`. `EditSourceResult.rowCapNotice` is declared (`types/sourceConfigEdit.ts:44`) and never read. The form is the only production caller of `patchSourceConfig`.
- **The server sends the field on an edit.** `SourceConfigEditService.reinfer` calls `CreateSourceEnvelope.buildRest`/`buildSql`, whose success branch sets `rowCapNotice`.
- **The source-kind table is right (AC5).**
  - `observedRowCount` is set in main code only by `RestSchemaInference.fromPage` (withheld when `pagination` is set) and the BigQuery types. SQL never sets it.
  - Sheets normalization forces `pagination = None` (`GoogleSheetsSourceConfig.scala:39`), so a Sheets edit can carry the notice.
  - BigQuery and GCS edits are refused (403 with the flag off, 400 otherwise); every other kind falls to the 400 `case _`.
  - A tuning-only edit returns `plain(saved)`.
- **`fetchError` and `rowCapNotice` are exclusive.** Both `Left` branches and the edit service's `recover` set only `fetchError`; the success branch sets `fetchError = None`. D1's placement matches this.
- **D1 works on unmount.** `useToast().push` dispatches to the store, and `send()` has no mounted check, so the push still runs after the form unmounts. A `duration: 0` toast is exempt from eviction (`toastsSlice.ts` `isEvictionExempt`).
- **D2.** `rowCapNoticeToast` returns null for an absent or empty notice, and is already shared by the REST, BigQuery, Sheets and GCS create forms.
- **D3 is feasible.** `SourceConfigEditReinferSpec` has `/rows1500` and uses `/fail`; the run cap default used there is 1000. The hel2225 and hel2227 specs already hold the `route.fetch()` and Sheets-edit patterns the e2e needs. The faked e2e answer is disclosed, and the backend guard covers the other half of the seam.
- **Spec delta.** It is an ADDED requirement on the existing `source-config-edit` capability. It agrees with that spec's envelope text (line 104) and contradicts nothing in "The source detail panel edits REST and SQL settings". No schema change is needed: the schema already has the field.
- **Coverage.** AC1 to AC6 each map to a task or the D3 proofs. No placeholders, no contradictions, no scope drift. The one backend file is test-only.
- `prior-reports.sh`: READY count=0.
- Not checked: `openspec validate` (the binary is not installed in this worktree yet).

### Stated selection criterion
"The form closes on success, so the message has to outlive it. The sticky warning toast (`duration: 0`) lives in the store and is what the Add source forms use (HEL-2225 D1), so a user reads the same sentence in the same place."

### Verdict: CONFIRM

### Non-blocking notes
- Task 1.5: assert the cap number and 1500 in the guard's text, as D3 says, not only that the field is defined.
- Task 1.2, unmount case: assert the toast after the PATCH resolves, so the test cannot pass on a push made before unmount.
- Task 3.4: the live-region check should name the region the warning lands in (`shared/ui/Toast.tsx` has a polite and an assertive one) and compare it with the Add source toast.
- If HEL-568 (S3) merges first, recheck the S3 row against `SourceConfigEditService`. It is a prediction today. The field-keyed push needs no code change either way.
- `workflow-state.md` says `TICKET_TYPE: feature` for a bug ticket.
- Existing behaviour, not in scope: if the user moves to another source during a save and opens its form, the old save's `onClose()` closes that new form (`SourceDetailPanel.tsx`, `onClose={() => setIsEditingSettings(false)}`). Do not widen this change for it.
