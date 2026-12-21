# Mutations (task 3.5)

Each mutation was applied to the finished code on its own line of work, the named specs were run, and the mutation was reverted by hand
(`git diff` of the final tree holds none of them). A test listed as failing is the only one that failed for that mutation unless noted.
Runs of the mutated code: `.concertino/scratch/HEL-2203/mut-A.txt` ... `mut-G.txt` (main checkout).

| # | Mutation | Specs run | Failed (the test that proves the check) |
| --- | --- | --- | --- |
| A1 | remove the numeric-name length check (`plainLength` guard) | RestRowShapeLimitsSpec | "be refused without writing it out: a 100-million-digit number costs next to nothing" (the later string-length check still refuses the number, after it is written out) |
| A2 | remove the column-count check | RestRowShapeLimitsSpec | "be refused over 1000 columns, with few rows" |
| A3 | remove the same-hash check | RestRowShapeLimitsSpec | "be refused when more than eight of them are in the header" |
| A4 | remove the cell-budget check | RestRowShapeLimitsSpec | "be refused over the value budget, from empty rows" |
| A5 | remove the header-text check | RestRowShapeLimitsSpec | "be refused over the response ceiling, with few cells" |
| B1 | remove the string name-length check | Limits, RowLimit, Boundary specs | "be refused over 1000 characters"; "load with a 1000-character name, and refuse one more character" |
| B2 | build every row of the reply instead of `maxRows` | same | "build only the rows it keeps, and still report the reply's row count" (allocation); "build only the rows the limit allows and report the reply's count" |
| C1 | price cells and header text on the rows in the reply, not on the rows to build | same | "build only the rows the limit allows..." (700 columns x 2,000 rows refused), the driver's long-sheet, inference and 100,000-row tests |
| D1 | log the parser exception again (`RestRequestIssuer`) | RestNonJsonReplyLogSpec | "fail with the curated message and leave none of its body in any logged event" |
| D2 | log the decode exception again (migration) | RestSourceConnectorMigrationLogSpec | "log the id and exception class of an undecodable legacy config, keep the credential out of the log, and still migrate the next row" |
| D3 | `CsvFieldScan` stores every field | ConvertFormat* | ConvertFormatWideRowSpec: both tests (allocation); the outcome table still passes |
| E1 | `parseRowCap` through `BigInt` as before | SourceReadLimitsHugeExponentSpec | "refuse a number with a huge exponent without allocating its digits" |
| E2 | `plainLength` forgets the minus sign | RestRowShapeBoundarySpec | "have a plain length that equals toPlainString's over every sign, scale and zero case" |
| E3 | count only stored characters in `CsvFieldScan`'s totals | ConvertFormatCsvTableSpec | "budget over the cap beats an uneven row"; "budget over the cap from fields past the width" |
| G1 | `JsonFlattener.leaves`: first pair wins instead of last | JsonFlattenerSpec (new test; no existing test pinned the winner) | "let the LAST pair of the walk win a collision, and return the paths sorted" |

Cycle 2 (route guards, `HeaderRowLimitRoutesSpec`; runs `mut-R1.txt` ... `mut-R3.txt`):

| # | Mutation | Failed |
| --- | --- | --- |
| R1 | `isLimitError` ignores the header-row limits (the one mapping behind every 422) | refresh, preview, infer (each `502`, not `422`) and run (`Pipeline execution failed`, no source name) |
| R2 | remove the column-count check | create (no `fetchError`), refresh, preview, infer, run (each `200`) |
| R3 | `testConnectionEphemeral` answers a failure | "leave the connection test answering 200 ok" |

BigQuery (`BigQueryRowWidthSpec`): red on `ListMap` (20,000 columns x 5 rows took 2,142 ms against 750 ms, `red-run-2.txt`), green on `VectorMap`. Its two
column-order tests pass on both: they are guards that the row output did not change.

Cycle 3 (BigQuery same-hash names, `BigQuerySameHashSpec`; runs `mut-M1.txt`, `mut-M2.txt`; red run `red-run-3.txt`: 2 of 4 failed on eedf1f9a4):

| # | Mutation | Failed |
| --- | --- | --- |
| M1 | drop the check in `BigQueryConnectorDriver.read` | "refuse nine column names in fetch and in inference"; "refuse nine sub-field names of a record inside a record" |
| M2 | check the top level only (no recursion into sub-fields) | "refuse nine sub-field names of a record inside a record" |

G1 (above) was run on the cycle-1 form of `JsonFlattener.leaves`; the file is now one word from origin/main (`HashMap` in the fold, which keeps
last-pair-wins), and the same test still pins that.

Guards that pass before the change and cannot fail by these mutations (labelled in their specs): `SourceReadLimitsHugeExponentSpec` "refuse a tiny
fraction..." and "keep reading ordinary whole numbers...", `ConvertFormatCsvTableSpec` (a table generated from the old code: it guards
behaviour, and E3 is its mutation), `PdfTextSupportLogSpec`.

Cycle 3c (`SourceReadLimitsSameHashSpec`, run `mut-M3.txt`; red run `red-run-4.txt`: 1 of 4 failed on the committed form, 3 are guards):

| # | Mutation | Failed |
| --- | --- | --- |
| M3 | put `groupBy` + `sorted.distinct` back in `tooManySameHash` | "answer as soon as the ninth different name with one hash code is seen" (it pulls all 20,000) |

The service-level test in `BigQuerySourceServiceSpec` ("answer a 422 on preview and refresh, and a fetchError on create...") is a guard: the mapping
already held before this cycle. It was not mutation-run; `BigQuerySameHashSpec` carries M1 and M2.
