## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed HEAD `7781103b0e8155d02527ed0675e38db77eeade37` against base `33ca086cb7a7d7080510400448a3464b86378ab5`
(resolved live by `resolve-review-base.sh`). Diff: `SqlConnectorConfigShapeSpec.scala` (+62/-14) and the change dir only;
`git diff --stat -- backend/src/main` is empty; the worktree is clean.

### Phase 1: Spec Review — FAIL

- AC1 (loopback / `.invalid` only): PASS. `publicResolver` is gone. The `RecordingResolver` answers only
  `InetAddress.getLoopbackAddress`, and the default `cfg` host is `db.example.invalid`. Grepping the spec for
  `93.184`, `getByName` and `example.com` finds nothing.
- AC2 (every assertion still passes and is red on its own mutation): PASS on fresh evidence (my own runs, below).
- Driver note (which branch refuses each case): addressed. Every refusal case asserts that the resolver was never
  asked, and the URL-syntax case pins `Egress refused: Invalid host:` and its charset or URI sub-branch for each host.
  (c) and (e) now turn red where the original spec stayed green.
- Design D1-D5: D1, D2, D3 and D4 are implemented as written. D5/D5a are only partly met (see the issue below).
- Constraint C1: honoured. The ledger records (h) as "not run" on the original spec, and no evidence shows a dial-out.
- Scope: test file plus change dir only. No regressions: the spec runs green, 27/27.

Issues:
1. Tasks 3.1 and 3.2 are ticked, but `mutations.md` contradicts them. Task 3.1 says to re-apply "each mutation (a)-(j)"
   on the new spec, "including (h) ... recording the failing assertion and the exception it threw". The ledger's
   new-spec column says "not re-run" for b, d, i1/i2, j1, j2, j4 and k. For (h) it says "The exception the dial threw
   was not observed", which D5a asked for. The ledger is the deliverable evidence for AC2, so it has to show what was
   actually run.

### Phase 2: Code Review — PASS

Gates I ran myself in `WORKTREE_PATH`:
- `nice -n 19 sbt -J-Xmx3g "testOnly com.helio.domain.connectors.SqlConnectorConfigShapeSpec"`: 27 run, 27 succeeded.
- `npm run check:scala-quality`: clean. The spec raises no new finding (122 lines, no inline FQNs).
- `npm run check:openspec`: clean. `npm run format:check`: clean. `npm run check:test-temp-dir-hygiene`: clean.
- No scalafmt config exists in `backend/`, and CONTRIBUTING has no Scala line-length rule. Line 73 is 155 characters,
  matching the existing lines 35 and 45.

Mutations the executor did not re-run, which I ran on the NEW spec. Each ran in a throwaway detached worktree at
HEAD under `.concertino/scratch/HEL-2102/eval-mut-c1`, against the full spec file, and was reverted. That worktree has
been removed. Raw logs are in `/home/matt/Development/helio/.concertino/scratch/HEL-2102/eval-mut-out/<mut>.txt`.

| Mut | New-spec result (mine) |
| --- | --- |
| base | 27/27 green |
| b `(?s).*` | red 11: every `refuse database` case |
| d `case other` returns a URL | red 1: `buildJdbcUrl throw a typed refusal` |
| i1 drop mysql | red 9: accept mysql, 6 refuse-dialect, connect case, execute/testConnection case |
| i2 drop postgresql | red 13: accept postgresql, 7 refuse-dialect, 3 accept-database, connect, execute/testConnection |
| j1 `[A-Za-z0-9]+` | red 1: accept `my-db_1.x$` |
| j2 `[A-Z0-9_.$-]+` | red 4: accept dialect postgresql/mysql, accept `app`, `my-db_1.x$` |
| j4 `[A-Za-z_.$-]+` | red 2: accept `my-db_1.x$`, `A1` |
| k `config.dialect.trim` | red 1: refuse dialect `mysql ` |
| h (c + d returning a MySQL URL) | red at the listener barrier, `List(58490, 58502) was not equal to List(58502)` (spec line 78), plus the execute and buildJdbcUrl cases. Dial exception, captured with a temporary `println` in the scratch copy of the spec only: `com.mysql.cj.jdbc.exceptions.CommunicationsException` (cause `CJCommunicationsException`) |

These counts match the original-spec column exactly, so the executor's claim that these cases are unchanged holds.
Every accept and refuse case is red on at least one mutation. The executor's claim about (h) also holds: it dials
only the loopback listener.

Code observations (none blocking):
- The `Try`-then-assert shape (D3) is correct. `outcome.foreach(_.close())` stops a regression from leaking a
  connection.
- The `ConcurrentLinkedQueue` is right for the `execute`/`testConnection` ExecutionContext threads. The asserts run
  after `Await.result`.

### Phase 3: UI Review — N/A

This is a backend test-only change. No Phase 3 trigger path changed.

### Overall: FAIL

### Change Requests

1. `openspec/changes/sql-config-shape-spec-loopback/mutations.md`: fill in the new-spec column for b, d, i1/i2, j1,
   j2, j4 and k, replacing "not re-run" with the actual red sets. Either re-run them or cite the evaluator logs in
   `/home/matt/Development/helio/.concertino/scratch/HEL-2102/eval-mut-out/`. The results are in the table above.
   Also give i1 and i2 a new-spec row each.
2. Same file, row (h): replace "The exception the dial threw was not observed" with the observed exception,
   `com.mysql.cj.jdbc.exceptions.CommunicationsException` (cause `CJCommunicationsException`). State how it was
   observed: a temporary outcome print in a scratch copy, because the D3 order fails at the listener first. That
   satisfies D5a and task 3.1.
3. If any row still cannot be filled with run evidence, untick tasks 3.1/3.2 or reword them to say what was actually
   done. Do not leave them ticked over a gap.

### Non-blocking Suggestions

- `red-original-spec-mutations.txt` already discloses that the original (b) run was piped through grep. It is
  corroborated: the identical 11-case red set on the new spec, whose `validateConfigShape` cases are byte-identical
  apart from the default host. No re-run is needed.
- In the URL-syntax case, `val Left(msg) = result` inside `withClue` throws `MatchError`, which does not carry the
  clue. A `Right` is caught earlier by `resolver.asked shouldBe Nil` in every mutation tried, so this is cosmetic.
  `result.left.toOption.getOrElse(fail(...))` would keep the host in the message.
