## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed at HEAD `92dcc42bf55baaf23b767e3e7d27f3cdebdd0295`, plus the uncommitted change directory. No product code exists.
"Docs" means the pages in `.concertino/scratch/HEL-542/docs/*.txt`. Nothing was run against Snowflake.

### What I verified (with evidence)

**Checkpoint 1, SQL REST API: sound.**
- The reference page documents every part D1 uses: `async=true`, the 45 s synchronous hold, `timeout` cancelling the statement, `202`/`429`, code `391908` on a `200`, and all the session parameters (query tag, `rows_per_resultset`, `client_result_chunk_size`, output formats).
- `PinnedExchange.apply` hands the live response to `read` and aborts the lane at the deadline, so D2's streaming reader fits it.
- `RowCapCeiling` is 25000, `PerPrincipalSlots` 4 and `SqlReadBudgetMb` 192, as the design says.

**Checkpoint 2, key pair only: sound.**
- The rollout page has the quoted phase, and says the dates vary by account and that reader and trial accounts are exempt.
- The PAT network-policy rule is now worded as a default. The 15-day default is documented.
- `docs/deployment.md` line 149 uses `--vpc-egress=private-ranges-only`, so public traffic has no fixed address. The claim holds.

**Checkpoint 3, cost: the Snowflake facts and arithmetic hold. The list of automatic reads still misses one kind (note 1).**
- 24 one-minute starts are 0.4 credit-hours; 24 times 11 minutes is 4.4. The 600 s auto-suspend default is documented.
- `EXPLAIN` "does not require a running warehouse"; the cloud-services use is stated.
- `useSourceSamples` and `useStepPreviewFetch` both read without a click, as the two automatic rows say.

**D5: the layers now claim only what they deliver.** With `->>` refused in the raw text and `multi_statement_count` 1, text that escapes the added parentheses has no documented way to chain a write. The accepted cases (`TABLE(f())`, external functions, secondary roles) are named, and the role is called the boundary.

**D9:** the handling-responses page says the default numeric forms apply only when no output format is sent, and that these formats can be set per request. Sending them avoids the contradiction in the page.

**D4:** `SourceSampleService` builds its own engine (line 67), so a second driver instance can carry 15 s.

### Stated selection criterion

none stated as a sentence. The transport is chosen by the table under "Checkpoint answers": "Size", "Known vulnerabilities", "Egress guard and deadline", "Row and byte limits", "Cancel", "Testing without an account".

### Prior change requests

- skeptic-design-1.md #1: "**D5 layer 2 is not independent of the scanner: the wrapper is itself a place to inject.**"
  - "refuse `->>` anywhere in the raw text, inside literals and comments too" — RESOLVED (D5 layer 1, second bullet; spec "A chain hidden in a string or a comment is refused").
  - "correct the "scanner gap" sentence to state what it depends on" — RESOLVED (D5 layer 2: "To leave them a text needs a `)` the scanner missed and then `->>` or a second statement").
  - "Add to task 4.1 a case with `->>` inside a string and inside a comment, with a mutation" — RESOLVED (task 4.1).
  - "Name the schema read as the exception and say why it is safe" — RESOLVED (D5 "so it needs no `EXPLAIN` first"; spec "The schema read sends only that subquery form with `LIMIT 0`").
- skeptic-design-1.md #2: "**The guard does not refuse staged files or dynamic names, although the spec says it SHALL.**"
  - Quoted staged files: "either refuse a `'..'` or `$$..$$` literal whose content starts with `@` ... or narrow the spec" — RESOLVED (D5 refuses such a string directly after `FROM` or `JOIN`; the spec tests `'@my stage/file.csv'`). A residue is in note 2.
  - "`TABLE(` followed by a literal or variable" — RESOLVED (D5 and the spec scenario).
  - "say what happens to an ordinary value such as `WHERE handle = '@bob'`" — RESOLVED (accepted, spec "Ordinary queries are accepted").
  - "settle `SELECT * FROM TABLE(my_proc())` ... State that it is accepted and add it to the "not stopped" list" — RESOLVED (D5 "Accepted, and not stopped by any layer"; the spec says the same).
- skeptic-design-1.md #3: "**D2/D3: the row being read is outside every memory limit.**"
  - "price each cell as it is parsed. Check the running row total ... and charge the pool before keeping the cell" — RESOLVED (D3; spec "Each value SHALL be counted ... before it is kept").
  - "Add to task 4.6 a row of many cells ... Prove that it stops mid-row" — RESOLVED (task 4.6; spec "One very wide row stops part way").
- skeptic-design-1.md #4: "**The cost answer and the form text leave out a read the user does not ask for.**"
  - "put this in the checkpoint 3 table as its own row (who triggers it, how often), and in the form text, the docs and the spec's cost requirement" — RESOLVED (its own row, shared editors named, form text "when someone opens or edits a pipeline", spec cost requirement, task 6.2).
  - "That choice belongs to the driver, so list both options for them" — RESOLVED (options (a) and (b)).

### Criterion drift

Unchanged. The same table and rows decide the transport.

### Verdict: CONFIRM

The three checkpoint answers are sound, and option (a) is reasonable while the flag is off for every tier. Nothing below changes a decision, but note 1 should be corrected before the driver reads the table.

### Non-blocking notes

1. **The cost table misses automatic Output previews; fix this before the checkpoint.** "The two automatic rows exist today" is not the full set.
   - After a run or a save in the editor, the page sends one `previewOutput` per Output (`usePipelineRunAndSaveActions.ts` `refreshVisibleOutputPreviews`, again from `usePipelineRunStream.ts` `onTerminal`, and `usePipelineDraftSettle.ts`).
   - Opening the Output editor sends one too (`useOutputSheetNode.ts`), and so does creating an Output.
   - Each is a `previewAtNode` engine read, so for Snowflake it is `EXPLAIN` plus the query. One click on Run with 5 Outputs is at least 6 reads.
   - The extra credits are usually small, because the warehouse is already up and the result cache is warm. They are not small for a query the cache cannot serve, such as one with `RANDOM()` or an external function.
   - The form text already covers it ("every pipeline run and preview"). The docs in task 6.2 should say it too. Option (b)'s text already names the output preview path.
2. **Staged file in other `FROM` positions.** D5 refuses a string only directly after `FROM` or `JOIN`, so `FROM t, '@s/f'` or `FROM ('@s/f')` may pass, while the spec says staged files "in a `FROM` or `JOIN`" SHALL be refused. It is a read, not a write. Either also cover a comma or `(` in a `FROM` list, or write "directly after" in the spec. Say whether leading spaces inside the string and the `$$@..$$` form are covered.
3. **"At least 0.4 credits a day"** contradicts the result-cache sentence below it: a run served from the cache may use no warehouse. Write "about 0.4 when each run starts the warehouse".
4. **"Testing does not start a warehouse" is a promise to the user that rests only on the docs.** Add to `first-real-test.md`: suspend the warehouse, test the connection, and confirm it stays suspended.
5. **Column type names appear in both cases in the docs** (`fixed` in the reference, `FIXED` and `TIMESTAMP_NTZ` in handling-responses). Match them case-insensitively, and test both.
6. **D1 wording:** "`202`, `429` and `503` mean not yet" is right for a poll. For the submit, `429` or `503` carries no handle and is never retried, so say it is an error.
7. **The 8 MiB reservation is not a strict bound on the cell being parsed.** Jackson's segments and the finished string exist together, so a 4,000,000-character cell can briefly need two or more times that. The same reservation is also meant to cover rows kept raw before the metadata. It is bounded, so this is a wording point.
