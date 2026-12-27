## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed at HEAD `92dcc42bf55baaf23b767e3e7d27f3cdebdd0295`, plus the uncommitted change directory. No product code exists.
"Docs" means the downloaded pages in `.concertino/scratch/HEL-542/docs/*.txt`. Nothing was run against Snowflake.

### What I verified (with evidence)

**Transport (checkpoint 1): sound.**
- Maven Central: `snowflake-jdbc-4.4.2.jar` is 99,370,512 bytes and the thin jar is 7,059,521 bytes. 5.0.1 is dated 2026-12-14.
- osv.dev: no open advisory for 4.4.2. There are 8 advisories in all, 3 published in 2026. This matches the design.
- "5.0.0 ignored the timeout, fixed in 5.0.1" is in `release-notes_clients-drivers_jdbc-2026.txt` line 21.
- Not checked: the 30 MB figure for 5.0.1 (the all-platform jar is 111 MB) and "about 50 dependencies".
- `rows_per_resultset`, `client_result_chunk_size`, `multi_statement_count` (string, default 1), `query_tag`, `timeout`, `202`/`429` as "not finished" and gzip for later partitions are all documented.
- `jackson-core` 2.18.11 is pinned in `backend/build.sbt:346`.

**Sign-ins (checkpoint 2): sound.** The SQL API lists no password sign-in. The rollout quote and the reader/trial exemption are in
`user-guide_security-mfa-rollout.txt`. The PAT network-policy rule is the default, not absolute (see notes).

**Cost (checkpoint 3): the arithmetic and Snowflake facts hold, but the list of Helio actions is incomplete** (change request 4).
- 60-second minimum per start: `user-guide_cost-understanding-compute.txt` lines 26-33.
- `EXPLAIN` needs no warehouse and uses some cloud-services credit: `sql-reference_sql_explain.txt`.

**D2/D3: `PinnedExchange` fits a streaming reader.** Its `read` callback gets the live entity, "must read the entity to its end or cancel it",
and the deadline aborts the lane. `ReadReservations.begin`/`PageHold` need no whole body. The memory claim does not hold (change request 3).

**D4: sound.** One deadline, a server-side `timeout`, one cancel per unfinished statement. `S3ConnectorDriver.TotalTimeout` is 15 s for the reason given.

**D6: sound.** The host is always a validated label list plus a constant suffix, and the guard still runs. `_` to `-` is documented
(`user-guide_admin-account-identifier.txt` lines 43 and 151).

**D7: sound.** Storage, owner-id read, redaction and token scrub follow existing code (`S3ConnectorDriver.loadKey`, `RestTokenRedaction`).

**D8:** the quoted row exists on the HEL-2274 branch (its `design.md` line 79).

**D5: two defects** (change requests 1 and 2).

### Stated selection criterion

none stated as a sentence. The transport is chosen by the comparison table under "Checkpoint answers": "Size", "Known vulnerabilities",
"Egress guard and deadline", "Row and byte limits", "Cancel", "Testing without an account".

### Verdict: REFUTE

The checkpoint choices (SQL REST API, key pair only, time as the cap) are right. Four parts of the design claim something the
mechanism does not deliver. All four have small fixes.

### Change Requests

1. **D5 layer 2 is not independent of the scanner: the wrapper is itself a place to inject.**
   - D5 says "only a query fits there, so a scanner gap does not become a write". That holds only while the text cannot close the added
     parenthesis and chain with `->>`.
   - Suppose a scanner gap hides `SELECT 1) ->> CALL p() ->> SELECT * FROM (SELECT 1` inside what it takes for a string. Wrapped, it becomes
     `EXPLAIN USING TEXT SELECT * FROM (SELECT 1) ->> CALL p() ->> SELECT * FROM (SELECT 1)`, a well-formed pipe chain with `EXPLAIN` on its
     first statement only.
   - The docs (`sql-reference_operators-flow.txt`) allow "any valid SQL statement" in a chain, run in order, and client tools "treat the
     chain of statements as a single statement". `multi_statement_count` 1 therefore cannot be relied on to stop it.
   - The raw keyword check does not cover `CALL`, `MERGE`, `COPY`, `GRANT` or `EXECUTE`.
   - It affects the connection test and the schema read too. The schema read runs the wrapped text with no earlier `EXPLAIN`.
   - Required: refuse `->>` anywhere in the raw text, inside literals and comments too, as D5 already does for `SYSTEM$`. Then correct the
     "scanner gap" sentence to state what it depends on. Add to task 4.1 a case with `->>` inside a string and inside a comment, with a mutation.
   - Also reconcile the spec: "Before a query runs, Snowflake SHALL have compiled it as a subquery" contradicts "the only statement sent is the
     query as a subquery with `LIMIT 0`". Name the schema read as the exception and say why it is safe.

2. **The guard does not refuse staged files or dynamic names, although the spec says it SHALL.**
   - `user-guide_querying-stage.txt` line 54: "you can enclose any URI string in single quotes", with the examples `'@~/path 1/file 1.csv'` and
     `'@my stage/path 1/file 1.csv'`.
   - The scanner blanks string bodies, so D5's `@` rule never sees `SELECT $1 FROM '@my stage/file.csv'`. The spec scenario tests only the unquoted form.
   - `sql-reference_identifier-literal.txt`: in a `FROM` clause `TABLE('name')` and `TABLE($var)` are synonyms of `IDENTIFIER(...)`. D5 refuses
     only `IDENTIFIER(`, while the spec refuses "dynamic names".
   - Required: either refuse a `'..'` or `$$..$$` literal whose content starts with `@` (after optional space) and `TABLE(` followed by a literal
     or variable, with tests, or narrow the spec to what the guard does. If refused, say what happens to an ordinary value such as `WHERE handle = '@bob'`.
   - In the same edit, settle `SELECT * FROM TABLE(my_proc())`. The docs allow it for procedures that only read. The spec says "procedure calls" are
     refused, but the guard cannot tell a procedure from a table function. State that it is accepted and add it to the "not stopped" list.

3. **D2/D3: the row being read is outside every memory limit.**
   - Rows are priced "before it is built", but the price needs the raw cells, and D2 collects a whole row of them first. The only bound on that
     row is 4,000,000 characters per cell. There is no bound per row.
   - 100 text columns of 4,000,000 characters is about 400 MB (Latin-1) or 800 MB (wider) held before the 192 MB check or the pool charge runs.
     The 8 MiB body reservation covers none of it.
   - BigQuery does not have this gap because its whole body is limited to 8 MiB. Removing that limit is what opens it here.
   - Required: price each cell as it is parsed. Check the running row total against what is left of 192 MB and charge the pool before keeping the
     cell, or set an explicit per-row raw limit that the reservation covers. Say so in D3 and in the spec's limits requirement.
   - Add to task 4.6 a row of many cells, each under the cell limit, whose sum is over the total. Prove that it stops mid-row.

4. **The cost answer and the form text leave out a read the user does not ask for.**
   - Opening a pipeline page samples every root source by itself. `usePipelineDetailAnalyze.ts` calls `useSourceSamples` ("one sample capture per root
     source when the page opens with nothing cached"), which calls `GET /api/data-sources/:id/sample`, which is an engine read.
   - For Snowflake that is `EXPLAIN` plus the full query, so it can start a warehouse and bill a minute with no click. An editor the pipeline is
     shared with can trigger it on the owner's credits.
   - The table lists only "Preview, sample", and the form says "Every pipeline run and preview reads again". Neither tells the driver or the user that
     opening a page spends credits.
   - Required: put this in the checkpoint 3 table as its own row (who triggers it, how often), and in the form text, the docs and the spec's cost
     requirement. The alternative is not to auto-sample `snowflake` sources. That choice belongs to the driver, so list both options for them.

### Non-blocking notes

- **Timestamps:** `developer-guide_sql-api_handling-responses.txt` contradicts itself: "number of nanoseconds since the epoch" with
  `"1611871777123456789"`, then "Float value (with 9 decimal places) of the number of seconds". Say which one D9 reads, what a value in the other form
  becomes (not a silently wrong date), and add it to `first-real-test.md`.
- **Sample deadline:** a sample goes through the same engine arm as a run (`SourceSampleService` calls `engine.loadRowsWithStats`), so one driver
  instance gives it 30 s. D4 wants 15 s. Say how the two are told apart, for example a second driver instance.
- **PAT wording:** "a service user needs a network policy to use one" is the default. An account can remove the requirement with
  `NETWORK_POLICY_EVALUATION = ENFORCED_NOT_REQUIRED` (`user-guide_programmatic-access-tokens.txt`). The recommendation stands; add "by default".
- **JWT account:** say whether `iss`/`sub` use the identifier as typed or with `_` replaced by `-`. The first real test should try the other form if refused.
- **Spec gaps against the design:** the account requirement accepts any 1 to 4 labels, while D6 refuses `privatelink` and `cn-`. `authMethod` is stored
  but is in no request or response description. The `INFORMATION_SCHEMA` limit is in no requirement.
- **"The existing keywords anywhere":** `leadingDenied` in `ReadOnlySqlGuard` is a leading-position list (`COMMENT`, `COPY` and `SET` can be column names).
  Name the seven DDL/DML words so the executor does not apply the long list anywhere.
- **Result code `391908`** ("the result set is too large, and the response does not include the entire result set") arrives with a `200`. Decide what the
  reader does with it, so a partial result is not reported as complete.
