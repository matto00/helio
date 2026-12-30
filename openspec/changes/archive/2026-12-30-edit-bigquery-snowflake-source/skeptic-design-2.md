## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed at `8df6157373df95fc73d27b2be2c6d0ee8d440e57` plus the uncommitted change folder. `prior-reports.sh`: `READY count=1`, read in full.
`openspec validate --strict`: valid. **One single point is left between this plan and a CONFIRM** (change request 1). It is about one text.

### What I verified (with evidence)

- **Editable and fixed keys (D1).** `ConfigMergePatch` refuses a fixed key before anything else, also beside an editable one; `null` removes a key.
  `BigQueryConnectorDriver.TablePattern` has no dot, colon, backtick, slash or `*`, and `tableBase` encodes each part. `SnowflakeStatements`
  sends the stored role. `security-access-control-overview.md` lines 446-458 support the primary-plus-secondary-roles statement;
  `reference.md` lines 867 and 882 support `DEFAULT_NAMESPACE` when `database` or `schema` is absent.
- **Who can edit (D2).** `findByIdOwned` runs before the flag checks; `confineScopedToken` lets a limited token reach `hooks` only. The plan builds
  the driver's ruling, tests each caller (5.4) and says plainly what a token can newly read and who pays. The open decision is stated as open.
- **BigQuery columns (D4).** Discovery document: `jobs.query` and `tables.get` list `cloud-platform.read-only`, `jobs.insert` does not;
  `QueryResponse.schema` is "Present only when the query completes successfully"; `JobStatistics2.schema` names dry runs; `numRows` exists.
  `bq-dry.txt` line 967: no charge. The statement-type and 1 GiB checks sit in `BigQueryReader.dryRun` and are kept.
- **Snowflake (D5).** `sf-explain.txt` line 21 and `sf-wh.txt` line 28 support the two facts used. The refresh route exists and works for a full token.
- **Form mechanics (D6, D6a).** A touched control is sent even when its value equals the stored one (`buildConfigPatch`), so "type and undo, save,
  confirm" does send a PATCH and can trigger the Snowflake refresh. With touched controls kept, the `fetchError` effect does not clear the message.
- **Sample drop (D7).** `EditSourceSettings.send` dispatches `sourceSampleDropped` and calls `dropPreview` for every kind, before the new refresh.
- **Create's error order (D3).** Now kept on purpose, which matches `validateSnowflakeCreate`.
- **No missing-button text.** The spec forbids naming a control the app lacks; tasks 4.2 and 5.9 test the stale-columns ways out.

Problem found: the busy and timeout texts of a BigQuery column read give advice that does nothing. See change request 1.

### Stated selection criterion

"**Goals:** the same edit path; no billed read caused by an edit alone; no change to the address, identity or bill a stored key is tied to."

### Prior change requests

- skeptic-design-1.md #1: "**Plan how a user gets the new columns once the edit form is closed.** The plan makes "old columns, new query" a normal state, and the app then offers nothing to leave it:"
  - "*Snowflake edited by an agent or the API* (D5): always in this state. The tool and the contract will say "until a refresh", but a source that has columns shows no refresh in the app, and helio-mcp has none by ruling. The agent would send the user to a control that does not exist." — RESOLVED. D6a row 1, the spec scenario "Old columns of a Snowflake source are read again", tasks 4.2 and 5.9. The missing button is ruled in `ticket.md`, comment 2.
  - "*Snowflake edited in the app, refresh failed* (D6): the repeat works only while the form is open. D6 itself calls a starting warehouse the likely cause, so a first failure is ordinary. After "Close" the form reopens untouched, and an untouched save sends nothing. The only way out is to type in the query and undo it, which nothing tells the user." — RESOLVED. The way out is now specified and tested (D6a row 2), and `ticket.md` comment 2 accepts this state. See the first note below.
  - "*BigQuery dry run without a schema, or a busy or failed one* (D4): saving the same query again sends nothing ("An edit that changes no stored value SHALL send nothing"). The plan says that a reply without a schema may turn out to be how live BigQuery always answers. Then every query edit in the app ends here, and `fetchError` names no next step."
    - Without a schema: RESOLVED. The text must say that saving again does not help (spec requirement and scenario).
    - Busy or failed: UNRESOLVED. D6a row 3 records that "The same text sends nothing", but no requirement or task tells the user, and the text shown says the opposite.
  - "Decide it in design.md, with a scenario and a task." and "If the driver rules it out of scope, record the ruling in ticket.md, and word those texts so that they do not point at a missing control." — RESOLVED, except for the busy and failed texts above.
- skeptic-design-1.md #2: "**`specs/source-config-edit`, "A config edit is validated exactly like create", contradicts the new requirement.** It still says without a source kind that `database` (in the fixed list) "SHALL be a `400` naming it"; the added requirement makes `database` editable on Snowflake." — RESOLVED. The delta now reads "On a `rest_api` or `sql` source a key that exists but is fixed after create ... (the other kinds state their own fixed keys)".

### Criterion drift

Unchanged.

### Verdict: REFUTE

### Change Requests

1. **After a BigQuery column read that failed for a passing reason, tell the user what works.** The description takes the same request slots and
   deadline as every BigQuery read, so it can end with `SourceReadLimits.PerPrincipalBusyMessage` ("Too many REST or BigQuery source reads are
   running at once ... then try again") or the 30 s timeout. The form then shows "Saved, but the source could not be read: ... then try
   again". But the form has been rebased: pressing Save sends nothing and closes it. If the user types and undoes the text first, the app asks for confirmation,
   sends the `PATCH`, the server sees no changed value, sends no dry run, and the form closes as a success. Both look like it worked, and the old
   columns stay. D6a row 3 knows this; the spec only covers the reply without columns. `ticket.md` comment 2 asks that "the texts and the
   contract say what really works".

   Smallest fix, with no new control or request: add to the spec requirement that after a failed BigQuery column read the form also says that
   the old columns stay, that saving the same text does not look for the columns again, and that a changed query or table does (free). It can be one
   sentence per kind beside the cost sentences, so the shared limit texts stay as they are. Add a scenario for a busy or timed-out dry run, name it in task
   4.2, put the text in `messages.md`, and say the same in the API contract skill.

   Making the repeat work instead is also fine (for example, a resent `query` or `table` is described again, since it is free), if D4, D6a and the
   "changes no stored value SHALL send nothing" rule are changed together.

### Non-blocking notes

- A Snowflake form closed after a failed re-read tells the user nothing when reopened. One sentence in `docs/snowflake-sources.md` (change the query and undo it, save,
  confirm) covers it, because that file is being changed anyway.
- D5 says that the tool description tells the agent "what a user can do (D6a)"; the `mcp-edit-in-place-tools` delta requires only "until it is refreshed ...
  no tool for". Add the user's way out to the delta, so that a test can hold it.
- `SnowflakeMessages.IncompleteMessage` and `DuplicateColumnMessage` also say that a saved query can't be changed. D10 covers them; list both in `messages.md`.
