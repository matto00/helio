## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed tree: ed3de9e817d526f75b3065b17c3eec04ff837a70 (main plus the untracked change dir).

Verdict: ESCALATION
Question: The ticket's AC2 ("a 50-column table of 25,000 rows reads") cannot hold together with AC3 ("the 192 MB total limit is unchanged") under the current `BigQueryRowEstimate`. Which one gives way?
Options: (a) keep both limits and the estimator, restate AC2 as the shape the total allows (for example 50 columns x 19,000 rows of 8-character values, or 38 columns x 25,000 rows), and add a test that a 50 x 25,000 read now fails with the total-size message instead of the page message; (b) tighten `BigQueryRowEstimate` (it is a measured upper bound from HEL-2211, so this is measurement work and arguably a scope change); (c) raise `BigQueryReadBudgetBytes` (this contradicts AC3)
Context: see "The contradiction" below. The design's green test (task 3.2: "25,000 rows in both modes") cannot pass on any implementation that keeps the 192 MB limit and the estimator. An executor would be pushed into injecting a larger `readBudgetBytes`, narrowing the fixture, or changing the estimator, and each of those is a requirements decision.

### The contradiction (arithmetic from cited lines)

- `BigQueryHeldRows.take` refuses with `BigQueryTotalMessage` once `counted + bytes > budgetBytes` (BigQueryHeldRows.scala:58). Each row is charged `BigQueryRowEstimate.rowBytes` *before* it is built (l.50).
- `rowBytes` = `SqlRowOverheadBytes` (256, SourceReadLimits.scala:279) + for **every** schema field `FieldBytes` (152 + 36 = 188, BigQueryRowEstimate.scala:17) + content (2 B per character of a string, 0 for null) (BigQueryRowEstimate.scala:25-37, 49-54).
- The budget is `SqlReadBudgetMb` = 192 MiB = 201,326,592 B (SourceReadLimits.scala:274-275, :130).
- The run path reads `maxRows + 1` rows (BigQueryConnectorDriver.scala:251-253), so a 25,000 cap is 25,001 held rows.

Per 50-column row: all-null cells 9,656 B; 1-character values 9,756 B; 8-character values (about what is needed for a 10,000-row page to pass 8 MiB on the wire) 10,456 B. Times 25,001 that is 241.4 MB, 243.9 MB and 261.4 MB, all over 201.3 MB. So the total-size message fires at 20,849, 20,636 and 19,254 rows. With 25,001 rows the most columns that fit are 41 (null or 1-character) and 38 (8-character). The shell computation is reproducible from the constants above.

So the ticket's premise that this table "would fit well within the 192 MB total" is false: the limit counts the estimated heap (about 12x the wire size here), not the wire bytes. The design restates the premise as fact (proposal "Why", design Goals) and does not check it.

### What I verified (with evidence)

- **D2, the issuer knows the body size: confirmed.** `RestRequestIssuer.decode` holds `entity: HttpEntity.Strict`, and `parse()` builds `PageResponse(_, response.headers)` with `entity.data.length` in scope (RestRequestIssuer.scala:162-169, 180-181).
- **D2, a defaulted `bodyBytes` on `PageResponse` is safe for its other callers: confirmed.** `git grep` over backend/src finds only constructor calls (RestApiConnectorDriver.scala:209, 221, 384; RestRequestIssuer.scala:164; DefaultReadExtractionSpec:47; RestPagedFetchDeadlineSpec:48, 55; RestPagingEarlyStopSpec:60; RestRetrySpec:95). It finds no `case PageResponse(...)` extractor, no `.copy`, and no equality assertion on a whole `PageResponse`. Positional two-argument calls compile with a defaulted third field. The reader's `issue` type, `Future[Either[String, JsValue]]` (BigQueryReader.scala:28), also has to change. `new BigQueryReader` is built only in BigQueryConnectorDriver.scala:179, so that change stays internal.
- **D6, the parse budget does not bind first: confirmed by calculation.** The budget is `DefaultReadBudgetMb` = 384 MiB (SourceReadLimits.scala:63; DefaultReadPools.scala:182). The estimate is 82·values + 82·keys + 4.25·body + 240·width (SourceReadLimits.scala:86-87). A 50-column cell `{"v":"xxxxxxxx"},` is about 17 B, with about 2 values and 1 key. A 4 MiB page is then about 247k cells, so about 61 MB + 18 MB ≈ 79 MB. The densest shape (`{"v":null},`, 11 B) at a full 8 MiB is about 223 MB. Both are under 384 MiB, and width is tiny (keys `f`, `v`). So the 8 MiB toStrict limit is the binding bound, and D6's "assert it returns rows" is a sound guard.
- **The 8 MiB page limit is Pekko's default here: confirmed.** backend/src/main/resources/application.conf has only `pekko.http.server.parsing.ignore-illegal-header-for` (l.21-25) and no `pekko.http.parsing.max-to-strict-bytes`. `git ls-files backend/src/main/resources backend/src/test/resources | grep .conf$` lists only that file. pekko-http-core 1.1.0 (build.sbt:259) reference.conf l.701 sets `max-to-strict-bytes = 8m`. `RestResponseReads.maxStrictBytes` reads that key (RestResponseReads.scala:18-22).
- **Seeds and the running maximum are sound.** Neither seed ever asks for more than today: today is `min(want, 10000)` (BigQueryReader.scala:86), the table seed with a 64 B cell is about 1,310 rows at 50 columns, and the query seed is at most 1,000. So no read that passes today can fail on its first page. The running maximum never grows the size after a narrow page, and the 2x margin covers rows wider than the average. The four `maxResults` sites are as cited (l.121, 149, 151, 191). Round trips at 50 x 8-character values (about 860 B per row, about 4,877 rows per sized page): table mode is `tables.get` + about 6 data pages, query mode about 6-7. Each page takes and releases one principal slot in turn (RestRequestIssuer.scala:85-104), and the 30 s deadline covers all of them. That is acceptable locally, and the design discloses it.
- **Stub:** BigQueryStub.scala has no `maxResults` handling (l.58-64, `script` gets the raw query string), so task 1.1's "honours maxResults" stub is real new work and is necessary. The existing BigQueryReadTotalLimitSpec ignores `maxResults` (5 rows per page whatever was asked) and should be unaffected.
- **Done-when coverage:** AC1 is covered by 1.2 (every reply under 8 MiB, with a stub that honours `maxResults`). AC3 is covered by 1.3 and 1.4. **AC2 cannot be met as written (above).** 1.2 is red on unchanged code (the 10,000-row page is over 8 MiB), but its green can never pass with the 192 MB limit intact.

### Change Requests (fold into the revision once the escalation is answered)

1. Re-derive the green shape of tasks 1.2/3.2 from `BigQueryRowEstimate` and the answer to the escalation. Under option (a), keep a fixture whose 10,000-row page is over 8 MiB (so the red still holds), and pick a row count that stays under 192 MB (for example 50 x about 18,000 at 8-character values, or fewer columns at 25,000). Add a third assertion: a 50 x 25,000 read fails with `BigQueryTotalMessage`, not `BigQueryPageMessage`. That proves the page limit is no longer what refuses it. Correct the proposal "Why" and the design Context, which say the result "fits well within the 192 MB total".
2. D3: define "leafColumns" (top-level fields, or flattened RECORD leaves) and guard a schema with zero fields (`max(1, leafColumns)`), so the table seed can never divide by zero.
3. Task 1.4 (the one row over 8 MiB) already passes on unchanged code. Label it a guard, and name the mutation that turns it red (for example, retry once with `maxResults=1` on the page message). 3.3 lists no mutation for it.
4. Task 1.3: state the fixture shape (cell width, and the `maxRows` used) and that it is red on unchanged code. For example, 1.3 MB cells with a stub that honours `maxResults`: unchanged code asks for 1,001 rows and fails with the *page* message, not the total one. Otherwise it is an unlabelled guard.

### Non-blocking notes

- D3 says `min(want - held, 10000)` everywhere. Today's poll site uses `page(want)` (l.149). That is harmless, but say whether the poll is meant to change.
- Mutation "target = full limit" will likely leave the integration test green (uniform rows land just under 8 MiB). It is caught only if the 3.1 unit spec asserts exact sizes, so make sure it does.
- No gate defect found: no mtime-ordering evidence is involved at this gate.
