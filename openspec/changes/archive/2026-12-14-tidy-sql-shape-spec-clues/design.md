## Context

See proposal.md (Why). Current spec (`SqlConnectorConfigShapeSpec.scala`, 122 lines, after HEL-2102 / cc0759b53):

- `:102-114` "refuse hosts that could carry URL syntax before resolving them, naming the branch": a loop over 7 hosts,
  `withClue(s"host '...': ") { resolver.asked shouldBe Nil; val Left(msg) = result; ... }`. ScalaTest's `withClue`
  only prepends its clue to `ModifiableMessage` exceptions (`TestFailedException` and kin); a `scala.MatchError` passes
  through undecorated, so the report shows `MatchError: Right(()) (of class scala.util.Right)` and no host.
- `:86-96` "surface the dialect refusal verbatim from execute and testConnection, never resolving the host": `execute`
  then `testConnection` in sequence, each with `val Left(msgN) = Await.result(...)`. A failure in the `execute` half
  ends the test before the `testConnection` half runs.
- `execute`'s Left message comes from `failureMessage` on `executeRaw`'s `Throwable`
  (`SqlConnectorDriver.scala:204`); `testConnection`'s comes from `SqlConnectionProbe.test` (`:351-354`). Each can be
  mutated independently.

## Goals / Non-Goals

**Goals:** every failure in the host loop names its host, including the non-`Left` case; the `execute` and
`testConnection` message checks are separate tests that each fail alone; mutation evidence before and after.

**Non-Goals:** splitting the host loop into one test per host (the ticket asks for the clue, not per-host tests;
the loop stops at the first failing host, which is acceptable and is named); the dialect-refusal `val Left(msg)` at
`:39` (each dialect is already its own named test, so the test name identifies the case; out of scope, may be tidied
for consistency only if it costs nothing); any production code.

## Decisions

**D1. Explicit match inside `withClue`.** Replace `val Left(msg) = result` with an explicit match, e.g.
`result match { case Left(msg) => <existing assertions>; case other => fail(s"expected an Invalid-host refusal, got $other") }`,
still inside the `withClue`, so the `fail`'s `TestFailedException` carries the host clue. Alternative rejected:
`result.isLeft shouldBe true` followed by `.left.get` — two statements, deprecated `.left.get`, and the failure says
only `false was not equal to true`.

**D2. Split the combined test.** Two tests: "surface the dialect refusal verbatim from execute, never resolving the
host" and the same for testConnection. Each owns a fresh `RecordingResolver`, matches its `Await.result` explicitly
(D1 shape, failing with the unexpected value), asserts its own message (`execute`: `Unsupported SQL dialect 'oracle'`;
`testConnection`: `postgresql, mysql` — unchanged substrings) and `resolver.asked shouldBe Nil`. Shared `bad` config
via `cfg(dialect = "oracle")` (default host stays `db.example.invalid`).

**D3. Mutation proof (red first).** Mutations, applied one at a time to production code, each reverted, full spec
file run each time (`testOnly com.helio.domain.connectors.SqlConnectorConfigShapeSpec`):

- **M1 (host clue):** `checkConfigEgress` returns `Right(())` without consulting `checkEgressHost` (resolver never
  asked, so the loop reaches the match). Original spec: red with a bare `MatchError`, no host in the report. New spec:
  red naming the first host (`host 'a?b': expected ...`).
- **M2 (execute message):** `execute` maps every `Left` to a different message (e.g. `"mutated"`). Original: the
  combined test red at the execute assertion. New: only the execute test red.
- **M3 (testConnection message):** `testConnection` maps its `Left` to `"mutated"`. Original: combined test red at the
  testConnection assertion. New: only the testConnection test red.
- **M4 (both):** M2+M3. Original: ONE failure reported (execute), the testConnection defect hidden. New: both tests
  red, each with its own message. This is the "one wrong message hides the other" proof.
- **M5 (non-Left from execute):** `execute` returns `Right(Seq.empty)` for the oracle config without resolving.
  Original: `MatchError`. New: a `fail` naming the unexpected value in the execute test only.

All mutations stay on the never-dial side: none gets past `validateConfigShape`/`buildJdbcUrl` into a connect, and the
spec's resolver answers loopback only (HEL-2102 C1 carries over: never run a mutation that could reach a public
address). Evidence: `red-before.txt` (original spec under M1-M5) committed BEFORE the spec edit, `after.txt` (new
spec under M1-M5, plus the clean green run), both in this change dir; `mutations.md` summarises the table.

## Risks / Trade-offs

- [The loop still stops at the first failing host] → accepted; the failure names that host, which is the AC.
- [`fail` inside a `match` in a `Unit` block] → `fail` returns `Nothing`, type-checks in either arm.
