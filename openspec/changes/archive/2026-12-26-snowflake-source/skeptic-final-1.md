## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed commit: `8861bca8adde28e477855fd5089d5794874f9491`, base `3e0b4692131e9624c038ee9f9f299818d8b43a07` (resolved live).
Nothing was sent to Snowflake. API calls used input the server refuses, or an answer mocked in the browser. A stored source was read with no
stored key, so it stopped before any request.

### What I verified (with evidence)

**Gates, my own runs on this commit**

| Gate | Result |
| --- | --- |
| `testOnly` over Snowflake, BigQuery, read-only guard, registry, brand, flag and service-account specs | 891 passed, 0 failed, 48 suites, 0 aborted |
| jest: Snowflake form, brands, brand picker, flags | 43 passed, 6 suites |
| typecheck, schemas, openspec, spec-structure, scala-quality, no-credential-leak, repo-integrity | exit 0 |

I did not repeat the full backend and frontend suites. I relied on the counts in evaluation-1.md and evaluation-2.md for them.

**A query that writes to a customer's Snowflake.** Not found.
- I read the lexer and the guard line by line. The start is an allow-list; `->>` and `SYSTEM$` are refused in the raw text; unsure text is
  an error.
- `readRows` sends the user's statement only after `EXPLAIN` of the subquery form succeeded. `multi_statement_count` is `"1"`.
- What stays possible (table functions, procedures in `FROM`, external functions, sequences) is named in design.md. Snowflake's own page says a
  procedure in `FROM` may not use DDL or DML.

**A key or token that leaves Helio.** Not found.
- Only the token is in a request. It lasts 300 s. `toString` is redacted, remote text is scrubbed before it is capped, and exceptions are
  logged by class name only.
- The leak spec has a positive control (a Pekko DEBUG line) and passes. `mut-token-scrub.txt` shows it failing without the scrub.
- In the running app, 18 refused calls (6 bad inputs on create, test and infer) echoed no input. The source list holds no `credentialId`.

**A request to another host.** Not possible from user input. The account is one to four plain labels plus a constant suffix, redirects are not
followed, no URL of a reply is used, and the statement handle is matched before it enters a path. The egress guard still runs.

**Memory.** Bounded at each step: 64 KiB pieces counted before parsing, 4,000,000 characters a value, 192 MB kept, 256 MiB received, and early
rows priced as heap (8 MiB). The shared pool is charged before a value is kept. Error bodies stop at 4 KiB.

**A statement left running.** `end()` cancels once, a handle that arrives late is cancelled too, and every statement carries the time left as
its server-side timeout. A lost submit reply is covered by that timeout, and the docs say what it can still cost.

**Cost statements.** I checked them against the saved Snowflake pages. `EXPLAIN` "does not require a running warehouse"; the 60-second
minimum, 0.4 and 4.4 credits a day are right. The shared-editor reads are stated in the docs and the form.

**Launch condition.** `docs/feature-flags.md` and the comment on the flag both name HEL-2288. The flag is off for every tier. A free user gets
`403 FEATURE_OFF` before the key is parsed.

**Migration.** V175 is V170's list plus `snowflake`, and V170 is still the newest on `origin/main`. It must be copied again before the merge.

**UI.** I looked at the form at 1440 and 390 px in both themes, the refused, failed-test and inferred states, the list and the detail page.
Fields, spacing, hints and tiles match the S3 form next to it. The key field is empty after a refused save. The only console line was the
browser's own for the mocked 400. An apparent missing Cancel button in my first light screenshots was my error: I had set the theme attribute
by hand. With the app's real theme setting it is black on white, as in the S3 and GCS forms.

### Verdict: CONFIRM

### Non-blocking notes

Notes 1 to 3 are one-line fixes worth making with the V175 recopy.

1. **`docs/snowflake-sources.md` line 44 and `first-real-test.md` ("The fingerprint the source shows") are wrong for a person using the app.**
   The API answers carry `keyFingerprint`, but no screen shows it (`git grep keyFingerprint` in `frontend/src` finds only the type). The owner
   cannot tick that line from the app. Either show it on the detail page, as GCS shows its service account, or say "the API response".
2. **Polls, partition reads and cancels send no `Content-Type`** (`SnowflakeStatements.request` with `HttpEntity.Empty`). The reference lists
   it as required for all operations, and its status-check example sends it. The same page says a missing one is read as JSON, so this should
   work. Sending `application/json` removes the doubt, above all for the cancel. The fake server claims to refuse what the documentation requires
   but checks this only on a submit.
3. **The cost note under the query leaves out the two buttons beside it.** Create and Infer schema can also start the warehouse, as the docs
   table says. The text is the one agreed at the checkpoint, so changing it is the driver's call.
4. **The form footer becomes a staircase after a failed connection test at 1440 px:** Infer schema right, Test connection and its message left,
   Create source right. It is readable and nothing overlaps. The rules used below 480 px (message on its own line, buttons kept right) would also
   suit this four-button footer.
5. `myorg-account123.snowflakecomputing.com`, pasted without `https://`, passes the account check and becomes a host with the suffix twice. It
   stays under Snowflake's domain, but the user gets a connection error instead of "not a URL".
6. When the shared rows pool is full, a preview or infer can wait 10 s for it and then read for 15 s, past the 20 s request timeout that D4
   means to stay under. BigQuery claims the pool the same way.

Screenshots and logs: `.concertino/scratch/HEL-542/skeptic-final/` in the main checkout. The verdict does not rest on file times.
