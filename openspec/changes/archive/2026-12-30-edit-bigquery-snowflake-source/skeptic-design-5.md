## Skeptic Report — design gate (round 5, skeptic-design-5.md)

Reviewed at `f95b9b7299280144963d538d24c214d740f7adb4` plus the uncommitted change folder; main's files read at `abf61b1fd`.
`prior-reports.sh`: `READY count=4`, all read in full. `openspec validate --strict`: valid. `git merge-tree HEAD origin/main`: no conflict.
Both change requests of round 4 are planned, with scenarios, red tests and deliberate faults. No new blocking fault found.

### What I verified (with evidence)

- **The cost sentences are true.** `refreshBigQuery` calls `inferSchemaFor`: for a query a dry run, then one real query with `maximumBytesBilled` 1 GiB
  (`BigQueryReader.query`; paging only reads that job's results); for a table `reader.table`, no query. `refreshSnowflake` reads the columns with `LIMIT 0`.
- **Old columns stay on a failure.** Both refreshes write only on `Right`. An empty `Right` is stored, so "none were found" is a needed answer and D6a has it.
- **The refresh reads the saved settings.** The route takes an id and no config, so typed text can't reach the read.
- **All column reads in the app are covered.** `git grep "refreshSource("` in `frontend/src` finds two callers: `editWarehouseSettings.rereadAfterSave` and
  `EmptySchemaAffordance`. The third read is BigQuery's inside the `PATCH`. D6a's one state covers these three and the new button.
- **Untouched controls.** `useEditSourceSettings` fills its state once, and the page keeps the panel while the list loads, so the rule is needed and can be built.
  `touched` already separates typed controls. Only touched keys are sent (`buildConfigPatch`), so an agent's query is no longer overwritten unseen.
- **The closed-form guard fixes a real fault.** `send` calls `onClose` after the read, and `SourceDetailPanel` passes `() => setIsEditingSettings(false)`, which closes any open form.
- **The pieces exist.** `ConfirmInline.ignoreRepeatClicks`; `SampleReadButton`'s `aria-disabled`; `clearAuth` handling in `sourceSamplesSlice` as the pattern for the slice.
- **`sourceReadFailures` left out for the button** is right: on main only the Google Sheets and Twitch notices are about it, for other kinds.
- **The two "no columns" texts** can be told apart: `BigQueryReader.describe` branches on query or table.
- **No sample is dropped by a re-read**, as `billed-source-reads` says for a schema refresh.
- **Texts and contracts.** The helio-mcp delta, the two reworded spec sentences and tasks 6.2 and 6.4 replace every text that said there is no such control.
- **The rest of the plan** (keys, tokens, dry run, Snowflake `PATCH` sending nothing) is unchanged since round 3, and the built code read above matches it.
- **Ticket.** Owner decision 2 is met: cost first, both kinds, nothing sent before the confirmation. Splitting BigQuery's sentence by mode is more exact than the decision's words.

### Stated selection criterion

"**Goals:** the same edit path; no billed read caused by an edit alone; no change to the address, identity or bill a stored key is tied to."

### Prior change requests

- skeptic-design-1.md #1: "**Plan how a user gets the new columns once the edit form is closed.** The plan makes "old columns, new query" a normal state, and the app then offers nothing to leave it:"
  - "*Snowflake edited by an agent or the API* (D5): always in this state. The tool and the contract will say "until a refresh", but a source that has columns shows no refresh in the app, and helio-mcp has none by ruling. The agent would send the user to a control that does not exist." — RESOLVED (D6a adds the control; scenario "New columns after an agent's edit"; the helio-mcp delta names it)
  - "*Snowflake edited in the app, refresh failed* (D6): the repeat works only while the form is open. D6 itself calls a starting warehouse the likely cause, so a first failure is ordinary. After "Close" the form reopens untouched, and an untouched save sends nothing. The only way out is to type in the query and undo it, which nothing tells the user." — RESOLVED (the button needs no touched control)
  - "*BigQuery dry run without a schema, or a busy or failed one* (D4): saving the same query again sends nothing ("An edit that changes no stored value SHALL send nothing"). The plan says that a reply without a schema may turn out to be how live BigQuery always answers. Then every query edit in the app ends here, and `fetchError` names no next step." — RESOLVED (D4 describes again on every save that names the key; without columns the text names "Re-read columns" and that it is billed)
  - "Decide it in design.md, with a scenario and a task. One small way that keeps D9: a "Re-read columns" action in `EditSourceSettingsWarehouse`, for a source with nothing touched, that asks for confirmation with the kind's cost and calls the existing refresh once. For BigQuery that refresh runs the query and is billed, so its sentence must differ from the edit's "nothing on BigQuery". Then let the BigQuery "no columns" text, the tool description, the contract skill and `docs/snowflake-sources.md` name that action." — RESOLVED (D6a, seven scenarios, tasks 6.2 to 6.6)
  - "If the driver rules it out of scope, record the ruling in ticket.md, and word those texts so that they do not point at a missing control." — RESOLVED, no longer applies: it is in scope.
- skeptic-design-1.md #2: "**`specs/source-config-edit`, "A config edit is validated exactly like create", contradicts the new requirement.** It still says without a source kind that `database` (in the fixed list) "SHALL be a `400` naming it"; the added requirement makes `database` editable on Snowflake." — RESOLVED (the delta reads "On a `rest_api` or `sql` source a key that exists but is fixed after create ... (the other kinds state their own fixed keys)")
- skeptic-design-2.md #1: "**After a BigQuery column read that failed for a passing reason, tell the user what works.** The description takes the same request slots and deadline as every BigQuery read, so it can end with `SourceReadLimits.PerPrincipalBusyMessage` ... Both look like it worked, and the old columns stay. D6a row 3 knows this; the spec only covers the reply without columns." — RESOLVED (D4 "also when the named value equals the stored one"; scenario "A failed BigQuery column read is repeated")
- skeptic-design-4.md #1: "**After a re-read the open form can show another query than the one that was read.** ... Plan it in D6a: after the list is fetched again, every untouched control shows the stored value of the new list, and touched controls keep what was typed. Extend the scenario "New columns after an agent's edit" (the form then shows the agent's query) and give its jest case a second list whose config differs." — RESOLVED (D6a "Success" bullet; the requirement's "every untouched control SHALL show the stored setting"; the scenario's "and the form shows the agent's query"; task 6.2 "a second source list whose config differs"; fault in 6.5)
- skeptic-design-4.md #2: "**"One read at a time" does not cover every column read that the app starts.** ... Two reads are missing:"
  - "`EmptySchemaAffordance`'s "Refresh source"." — RESOLVED (D6a names it; scenario "A source without columns"; tasks 6.2, 6.3 and 6.5)
  - "The read inside a BigQuery save: the `PATCH` waits for the dry run, up to 30 s." — RESOLVED (D6a "from the moment it is sent until its read ends (the `PATCH` with BigQuery's dry run included)"; task 6.2 "a slow BigQuery save")
  - "Let one running state per source cover all of them ... For free kinds the affordance may stay as it is, if the plan says so." — RESOLVED (D6a: one slice; "Other kinds' "Refresh source" stays as it is: their reads are free")

`events.jsonl` holds no `escalation.answered` for the owner's decisions; `ticket.md` records them. No disposition above rests on them: each rests on the artifacts.

### Criterion drift

Unchanged. A read behind its own confirmation is asked for by the user, so "no billed read caused by an edit alone" still holds.

### Verdict: CONFIRM

### Non-blocking notes

- **"Unsaved changes" must compare values, not `touched`.** After a save whose read failed, the touched controls stay touched although they are saved (D6). That is the most likely moment to press
  "Re-read columns". If the sentence rests on `touched.size > 0`, the confirmation says that typed changes are not used when they are. Compare with the source from the new list, and add a jest case.
- **Say when the kept outcome goes away.** D6a keeps the last outcome per source but not for how long. As written, every later opening of the form could say "columns were read" or repeat an old failure. For example, drop it when
  a form that showed it closes or is changed, and at the start of the next read. After a save that closed its own form there is nothing left to tell.
- **A confirmed save that is refused (`400`, `403`) after its form was closed** has no read to report. Clear the running state then too, and let the reopened form say that the settings were not saved.
- **Fetch the list again after a failed re-read as well.** If an agent's query is what fails, the form otherwise shows the old query under the new query's error.
- **An answer after sign-out** must not write an outcome into the next session's slice. `sourceSamplesSlice` solves this with an epoch.
- `rereadAfterSave` and "Refresh source" call the same service function; one thunk for all column reads of these kinds would make the "one at a time" rule hold in one place (`condition`), not in three disabled buttons.
