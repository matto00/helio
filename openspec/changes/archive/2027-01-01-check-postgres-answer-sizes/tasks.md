## Standing Constraints

- [C1] Public text (commits, openspec, comments, test names, PR) says only that incoming data is checked for size before it is read.
- [C2] `SqlRowReader.scala` is not edited.
- [C3] No new user-facing text; a refusal uses a message Helio already has.

### Backend

- [x] 1.1 Write the specs of the Tests group first and run them
- [x] 1.2 `PgAnswerLimits.scala`: the constants of D2 and D3; `SourceReadLimits.scala`: the comment on the fetch limit
- [x] 1.3 `SourceRowsPool.scala`: `RowsAccount` charges and returns what is above the reserve, and holds the reserve from before the connection opens (D3)
- [x] 1.4 `PgAnswerLimits.scala`: the limits of a read and of everything else, made from `SqlReadCaps` (D3); the fixed figures are fields, so a spec can set them small
- [x] 1.5 `PgAnswerStream.scala` and a file for the content rules: the check of D1 to D3, notices and notifications left out; the requests the driver sends
- [x] 1.6 `PgCheckedSockets.scala`: `PgCheckedSocket`, `PgCheckedSslSocket` (D4)
- [x] 1.7 `SqlEgressSocketFactories.scala`: `ConnectTarget` carries the limits, `PgEgressSocketFactory` makes `PgCheckedSocket`
- [x] 1.8 `SqlTls.scala`: both factories wrap; `insecure` names `SqlTlsPgPreferFactory`
- [x] 1.9 `SqlConnectorDriver.scala`: drop `maxResultBuffer`, add `gssEncMode` and `binaryTransferDisable`, pass the limits
- [x] 1.10 `SqlPooledAccess.scala`, `SqlOpenConnection.scala`: close a connection that keeps more than the figure of D3 instead of pooling it; statement cache off
- [x] 1.11 `SqlClaimedRead.scala`: one shared helper attaches and detaches the account and turns a refusal for room into the busy refusal
- [x] 1.12 `build.sbt`: driver 42.7.15; correct the comment in `SqlDriverSendCheck.scala` and the split specs in `SqlConnectorGuardSpec.scala` (D7)
- [x] 1.13 `connectors/README.md`: a short section on the check and its limits (in `connectors/PG-ANSWERS.md`, linked from the README, which is over its size budget)
- [x] 1.14 After the merge of HEL-2279: `SqlSyncRead.scala` uses the helper of 1.11 for each of its statements, a sync without room gives the busy answer, and one with a bound value reads a batch over the small limit; run the `SqlSync*` specs

### Tests

- [x] 2.1 `PgAnswerStreamSpec`: every rule and total of D1 to D3, each answer delivered whole and split at every byte; skip, end of stream, a repeated refusal
- [x] 2.2 Cost: for each message type with a weight in D3, for rows, the row being built, number conversion, the read buffer and what type lookups leave with the connection, measure what the driver (42.7.15) holds and show the weight is not below it; the driver's softly held strings cleared (`PgAnswerWeightsSpec`, with softly held strings counted in the figure; `PgAnswerHeapSpec`, run on its own with them cleared)
- [x] 2.3 In-process server on 127.0.0.1 port 0: refusals through `SqlConnectorDriver`, before and after login, plain and TLS, with memory bounded
- [x] 2.4 Repeated reads on one pooled connection, with notices at login and at the end of each transaction: the connection keeps none of them
- [x] 2.5 The account, with small limits: ordinary reads charge nothing; a large second batch is charged and returned exactly; a type lookup during a batch is counted; large row caps and a run of two roots too
- [x] 2.5c One read held when its second batch arrives, while the largest row of it is converted, and during a type lookup: what the driver is measured to hold (42.7.15) is not above what the account says then
- [x] 2.5d Small limits, nothing else running: a result over the read's budget gives the budget message, one just within it is read, also with one very large cell
- [x] 2.5a No room: the busy message, the connection closed, the account at zero; detached after success, failure, cancel and deadline
- [x] 2.5b Several large reads at once stay inside a small pool, deterministically (latches, no sleeps)
- [x] 2.6 Reads of many different query texts on one pooled source: what the connection keeps stays under its figure, and one above it is closed, not refused
- [x] 2.7 Sockets: every public method delegated; one stream per socket; a foreign socket refused; `verify` and `insecure` refuse and accept as before
- [x] 2.8 Connection test: over its limit gives "SQL connection failed"; within it succeeds
- [x] 2.9 Real embedded PostgreSQL, plain and TLS with SCRAM: 500 rows of 1,664 columns, a cell just under the limit, a long error, many notices, cancel, a second pooled read
- [x] 2.10 Real server, one statement repeated past the driver's threshold, with a bound parameter: arrays stay text, binary numbers and dates are read as before
- [x] 2.11 Guard and driver agree (D7): judged by a real server, its refusal told apart by its text, with `standard_conforming_strings` on and off
- [x] 2.12 A refused connection is closed and the next pooled read opens a new one
- [x] 2.13 Mutations: remove each rule in turn and show a test that fails; keep the record with the run's evidence
- [x] 2.14 Measured before and after, kept with the run's evidence: speed of an ordinary read, plain and TLS; how many 1,000-row reads of text run side by side
- [x] 2.15 List checks (`EmptyClusterList`), the changed specs, then the gates
