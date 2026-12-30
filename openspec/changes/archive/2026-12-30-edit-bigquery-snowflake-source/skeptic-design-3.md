## Skeptic Report — design gate (round 3, skeptic-design-3.md)

Reviewed at `8df6157373df95fc73d27b2be2c6d0ee8d440e57` plus the uncommitted change folder. `prior-reports.sh`: `READY count=2`, both read in full.
`openspec validate --strict`: valid.

### What I verified (with evidence)

- **The new repeat works as designed (D4, D6, D6a).** Today `EditSourceSettings.send` calls `form.rebase` on a `fetchError`, which empties the touched set, so
  the change to "touched controls stay touched" is needed and enough: `buildConfigPatch` sends every touched control whatever its value, and the effect that
  clears `fetchError` runs only when `touched` changes. On the server, `ConfigMergePatch` reports only changed keys, so planning the BigQuery description on the
  keys the patch *names* is a real change, and D4 says so. It costs nothing: a dry run or `tables.get`. The spec requirement, three scenarios and
  tasks 4.2 and 5.9 cover it. The baseline rule "An edit that changes no stored value SHALL request nothing" is for `gcs` and `s3` only, so there is no conflict.
- **BigQuery description (D4).** `BigQueryReader.dryRun` already holds the `SELECT` and 1 GiB checks and gets the whole reply. `tableInfo` refuses views,
  external tables and snapshots, so an edited `table` can't get columns for something a run would refuse. Discovery document: `jobs.query` and `tables.get`
  list `cloud-platform.read-only`, `jobs.insert` does not; `QueryResponse.schema` is "Present only when the query completes successfully";
  `JobStatistics2.schema` is for dry runs. `bq-dry.txt` line 967: no charge. The doubt about the reply's schema is stated as open, not hidden.
- **Snowflake (D5).** Create and refresh are the only paths that send `LIMIT 0`. The plan sends nothing on a `PATCH` and uses the existing refresh route, which
  `refreshSource` already serves for `snowflake`. `sf-wh.txt` line 28: 60-second minimum.
- **Keys and reach (D1, D2).** `TablePattern` has no dot, colon, backtick, slash or `*`. The table and Snowflake key sets match the payload fields.
  `findByIdOwned` runs before the flag checks. The token rule is built as ruled, tested per caller (5.4), and what a token can newly read is told plainly.
- **Sample drop (D7).** `send` dispatches `sourceSampleDropped` for every saved edit, whatever the kind.
- **Spec deltas.** Diffed with the baselines: no other requirement text or scenario is lost; the one stale requirement in `snowflake-connector` ("SHALL NOT be
  editable") is replaced. The other places that say these sources can't be changed (four Scala files, the connectors README, `docs/snowflake-sources.md`) are in
  D10, D11 and tasks 2.5 and 3.1.
- **Ticket.** Each "Done when" item and each driver ruling has a task.

### Stated selection criterion

"**Goals:** the same edit path; no billed read caused by an edit alone; no change to the address, identity or bill a stored key is tied to."

### Prior change requests

- skeptic-design-1.md #1: "**Plan how a user gets the new columns once the edit form is closed.** The plan makes "old columns, new query" a normal state, and the app then offers nothing to leave it:"
  - "*Snowflake edited by an agent or the API* (D5): always in this state. The tool and the contract will say "until a refresh", but a source that has columns shows no refresh in the app, and helio-mcp has none by ruling. The agent would send the user to a control that does not exist." — RESOLVED (D6a row 1; scenario "Old columns of a Snowflake source are read again"; `ticket.md` comment 2 rules out the button. Wording: first note below.)
  - "*Snowflake edited in the app, refresh failed* (D6): the repeat works only while the form is open. D6 itself calls a starting warehouse the likely cause, so a first failure is ordinary. After "Close" the form reopens untouched, and an untouched save sends nothing. The only way out is to type in the query and undo it, which nothing tells the user." — RESOLVED (D6a row 2, the same scenario, and task 3.1 puts the steps in `docs/snowflake-sources.md`)
  - "*BigQuery dry run without a schema, or a busy or failed one* (D4): saving the same query again sends nothing ("An edit that changes no stored value SHALL send nothing"). The plan says that a reply without a schema may turn out to be how live BigQuery always answers. Then every query edit in the app ends here, and `fetchError` names no next step." — RESOLVED (without a schema: the text says that saving again does not help; busy or failed: saving again now sends the dry run again, D4 and D6a row 3)
  - "Decide it in design.md, with a scenario and a task." / "If the driver rules it out of scope, record the ruling in ticket.md, and word those texts so that they do not point at a missing control." — RESOLVED (D6a; `ticket.md` comment 2; the spec forbids naming a control the app lacks)
- skeptic-design-1.md #2: "**`specs/source-config-edit`, "A config edit is validated exactly like create", contradicts the new requirement.** It still says without a source kind that `database` (in the fixed list) "SHALL be a `400` naming it"; the added requirement makes `database` editable on Snowflake." — RESOLVED (the delta reads "On a `rest_api` or `sql` source a key that exists but is fixed after create")
- skeptic-design-2.md #1: "**After a BigQuery column read that failed for a passing reason, tell the user what works.** The description takes the same request slots and deadline as every BigQuery read, so it can end with `SourceReadLimits.PerPrincipalBusyMessage` [...] Both look like it worked, and the old columns stay. D6a row 3 knows this; the spec only covers the reply without columns." — RESOLVED by the alternative that request offered ("Making the repeat work instead is also fine [...] if D4, D6a and the "changes no stored value SHALL send nothing" rule are changed together"). All three are changed: D4 describes again "also when the named value equals the stored one", D6a row 3 matches, and the spec rule is now "An edit that names only `rowCap` SHALL send nothing". Scenario "A failed BigQuery column read is repeated" covers the open and the reopened form.

### Criterion drift

Unchanged.

### Verdict: CONFIRM

### Non-blocking notes

- **Fix this wording before the tool text is written.** `specs/mcp-edit-in-place-tools` tells the agent that the user can read the columns again "by saving and confirming the query
  again in the source's settings". A reopened form is untouched, and an untouched save sends nothing and closes. Say what D6a says: change the query (typing something and taking it
  out again is enough), save and confirm. Use the same words in the API contract skill.
- `specs/source-config-edit`: "Only changed keys SHALL be sent" stands beside "also when the confirmed values equal the stored ones". Use the baseline's wording, "exactly the keys whose
  controls the user changed", so nobody drops a control that was changed back.
- D9 says "A changed query, table, database or schema asks for confirmation". Read it as "a touched control", as the scenarios need.
- Whether BigQuery's dry run returns columns over `jobs.query` decides if a query edit can give new columns in the app at all. Put this near the top of the PR body and of the check before the flag goes on.
