## Skeptic Report — design gate (round 4, skeptic-design-4.md)

Reviewed at `f95b9b7299280144963d538d24c214d740f7adb4` plus the uncommitted change folder; main's files read at `abf61b1fd`.
`prior-reports.sh`: `READY count=3`, all read in full. `openspec validate --strict`: valid. `git merge-tree HEAD origin/main`: no conflict.
The approach is sound. Two gaps in D6a are left, each fixed by a few lines of plan (change requests 1 and 2).

### What I verified (with evidence)

- **The cost sentences are true.** `refreshBigQuery` calls `inferSchemaFor`: a query gets the dry run, then the real query with `maximumBytesBilled` 1 GiB;
  a table gets `tables.get` and `tabledata.list` (`BigQueryReader.table`), no query. `refreshSnowflake` reads the columns with `LIMIT 0`. Telling the two BigQuery modes
  apart is more exact than decision 2 and does not contradict it.
- **Saved settings are what is read.** `SourceRefreshPreviewOps.refresh` loads the row with `findByIdOwned`, so typed text can't reach the read, and only the owner can press.
- **A failed read keeps the old columns.** `refreshBigQuery` and `refreshSnowflake` write only on `Right`.
- **The confirmation.** `ConfirmInline` has `ignoreRepeatClicks` (`detail > 1`; the keyboard still works), which the double-click sentence needs.
- **State outside the form is needed.** `SourceDetailPanel` keys the form by source id, clears `isEditingSettings` on a source change, and its "Edit settings" toggle stays
  enabled during a save. So a form can go away while its request runs, and `send` then calls the old `onClose`, which closes whatever form is open. The guard fixes a real fault.
- **The form survives the list being fetched again.** `SourceDetailPage` keeps the panel while the status is `loading`, so the form can say that the columns were read.
- **No sample is dropped.** This matches `billed-source-reads` ("A ... schema refresh SHALL NOT invalidate a billed source's sample").
- **`NoColumnsMessage`** comes only from `describe`, which knows whether it was a query or a table, so two texts are easy.
- **Contracts.** The helio-mcp delta names a control that will exist. Tasks 6.2 to 6.6 cover the texts, the docs, the contract and the faults.
- **The rest of the plan** is unchanged since round 3 apart from recording the owner's answers, and the built code matches it (`WarehouseSourceConfigEdit`,
  `SourceConfigEditService.reinfer`, `BigQueryReader.describe`).

### Stated selection criterion

"**Goals:** the same edit path; no billed read caused by an edit alone; no change to the address, identity or bill a stored key is tied to."

### Prior change requests

- skeptic-design-1.md #1: "**Plan how a user gets the new columns once the edit form is closed.** The plan makes "old columns, new query" a normal state, and the app then offers nothing to leave it:"
  - "*Snowflake edited by an agent or the API* (D5): always in this state. The tool and the contract will say "until a refresh", but a source that has columns shows no refresh in the app, and helio-mcp has none by ruling. The agent would send the user to a control that does not exist." — RESOLVED (D6a adds the control; the helio-mcp delta names it. A new fault inside that flow is change request 1.)
  - "*Snowflake edited in the app, refresh failed* (D6): the repeat works only while the form is open. D6 itself calls a starting warehouse the likely cause, so a first failure is ordinary. After "Close" the form reopens untouched, and an untouched save sends nothing. The only way out is to type in the query and undo it, which nothing tells the user." — RESOLVED (the button works in an untouched form)
  - "*BigQuery dry run without a schema, or a busy or failed one* (D4): saving the same query again sends nothing ("An edit that changes no stored value SHALL send nothing"). The plan says that a reply without a schema may turn out to be how live BigQuery always answers. Then every query edit in the app ends here, and `fetchError` names no next step." — RESOLVED (a repeated save describes again; without columns the text names "Re-read columns" and that it is billed)
  - "Decide it in design.md, with a scenario and a task. One small way that keeps D9: a "Re-read columns" action in `EditSourceSettingsWarehouse`, for a source with nothing touched, that asks for confirmation with the kind's cost and calls the existing refresh once. For BigQuery that refresh runs the query and is billed, so its sentence must differ from the edit's "nothing on BigQuery". Then let the BigQuery "no columns" text, the tool description, the contract skill and `docs/snowflake-sources.md` name that action." — RESOLVED (D6a, six scenarios, tasks 6.2 to 6.6)
  - "If the driver rules it out of scope, record the ruling in ticket.md, and word those texts so that they do not point at a missing control." — RESOLVED, no longer applies: it is in scope.
- skeptic-design-1.md #2: "**`specs/source-config-edit`, "A config edit is validated exactly like create", contradicts the new requirement.** It still says without a source kind that `database` (in the fixed list) "SHALL be a `400` naming it"; the added requirement makes `database` editable on Snowflake." — RESOLVED (the delta reads "On a `rest_api` or `sql` source a key that exists but is fixed after create ... (the other kinds state their own fixed keys)")
- skeptic-design-2.md #1: "**After a BigQuery column read that failed for a passing reason, tell the user what works.** The description takes the same request slots and deadline as every BigQuery read, so it can end with `SourceReadLimits.PerPrincipalBusyMessage` ... Both look like it worked, and the old columns stay. D6a row 3 knows this; the spec only covers the reply without columns." — RESOLVED (built: `describe = patch.fields.contains(target)`; the scenario "A failed BigQuery column read is repeated" is unchanged)

`events.jsonl` holds no `escalation.answered` for the owner's decisions; `ticket.md` records them. No disposition above rests on them: each rests on the artifacts.

### Criterion drift

Unchanged. The button is a read that the user asks for, so "no billed read caused by an edit alone" still holds.

### Verdict: REFUTE

### Change Requests

1. **After a re-read the open form can show another query than the one that was read.** This is the case the button is for: an agent edits the query while the user has the app open.
   The list of sources is fetched only while its status is `idle` (`SourceDetailPage`, `SourcesPage`, `ResourceContextList`), so the page still holds the old config and the form is prefilled
   with the old query. The refresh reads the saved, new query. Then `fetchSources` replaces the `source` prop, but `useEditSourceSettings` fills its state once
   (`useState(() => initEditState(source))`), and D6a keeps the form open. Result: the form says that the columns were read, above a query that does not have those columns. If the user
   now changes that text and saves, the agent's query is overwritten. Until now a successful save closed the form, so this state could not arise.
   Plan it in D6a: after the list is fetched again, every untouched control shows the stored value of the new list, and touched controls keep what was typed. Extend the scenario "New columns after an
   agent's edit" (the form then shows the agent's query) and give its jest case a second list whose config differs. A test with one fixed source would not see the fault.

2. **"One read at a time" does not cover every column read that the app starts.** The spec says "While a column read of a source that the app started is running, the app SHALL NOT start another for it". D6a's
   running state covers the button and "the read after a Snowflake save". Two reads are missing:
   - `EmptySchemaAffordance`'s "Refresh source". It is on the same page, below the open form, whenever the source has no columns. For Snowflake that is ordinary: create's column read
     failed because the warehouse was starting. Both controls call the same refresh, so pressing one and then the other sends two billed reads.
   - The read inside a BigQuery save: the `PATCH` waits for the dry run, up to 30 s. "Edit settings" can be toggled meanwhile, and a reopened form offers the button.

   Let one running state per source cover all of them: "Refresh source", "Re-read columns", and a confirmed save from the moment it is sent until its read ends (this also closes the gap between a
   Snowflake `PATCH` and its refresh). "Refresh source" is disabled while it is set. Say so in D6a and tasks 6.2 and 6.3, with a case for a source without columns. For free kinds the
   affordance may stay as it is, if the plan says so.

### Non-blocking notes

- **An answer after the form was closed.** The spec wants the form to say how the read ended, but a reopened form only sees its buttons come back. Keeping the last outcome with the running state would tell a user why a
  read they may have paid for failed. Otherwise say in D6a that it is not shown.
- **A table without columns:** "reading again finds none either", but a refresh stores the empty list (`refreshBigQuery` writes whatever `Right` holds), so the old columns go and the
  form says that the columns were read. Say that no columns were found.
- `messageOf` in `EditSourceSettings` falls back to "Failed to save the settings." A re-read saves nothing; give it its own fallback.
- Reporting to `sourceReadFailures` does nothing for these kinds: its only listeners are the Google Sheets and OAuth grant notices. Leave it out, or keep it knowingly.
- After the confirmation closes, focus falls to the page body when the button is `disabled`. `SampleReadButton` uses `aria-disabled` for this reason. Give "columns were read" a `role="status"`.
- `.edit-source-settings__actions` has no `flex-wrap`; a third button may need it at 390 px (task 6.6 looks there).
- Module state outside the form must be listed in `sessionModuleStateAllowlistRest.ts` or be cleared on sign-out; its test will say so.
