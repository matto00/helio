## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed HEAD 33ca086cb7a7d7080510400448a3464b86378ab5 (change dir untracked).

### What I verified (with evidence)

- **Branch per case today (live code).**
  - `connect` (`SqlConnectorDriver.scala:171-172`): `validateConfigShape` runs before `resolveConfigEgress`, so the
    oracle case is refused by the shape check and never resolves. Confirmed.
  - `execute`/`testConnection` oracle: `runGuarded` runs `ReadOnlySqlGuard.check(query, "oracle")` first
    (`:246`; an unknown dialect gets both scanners, `ReadOnlySqlGuard.scala:79`, and `SELECT 1` passes), then
    `connect` throws `SqlConfigRefusedException`, which `SqlFailureMessage` (`:16-18`) passes through verbatim.
    Shape branch. Confirmed.
  - `checkConfigEgress` hosts (`ContentSourceEgressOps.scala:125-145`, pattern `ContentSourceSupport.scala:120`):
    `a?b`, `a/b`, `a#b`, `u@h`, `a b` fail the charset (`Invalid host: '...' contains a disallowed character`);
    `h:5432` passes the charset (`:` is allowed) and fails the URI round-trip; `h\n` passes the charset (Java `$`
    before a final terminator, `findFirstIn`) and fails at the URI constructor or round-trip. All seven are
    `EgressCheck.Invalid`, so `checkConfigEgress` gives `Left("Egress refused: Invalid host: ...")`. D2's prefix is
    correct for every host.
  - `buildJdbcUrl` never resolves. Confirmed.
- **D1 (can the recording assertion be absorbed?).** `checkResolvedHost` calls `resolveHost(host) match` with no
  `Try` around it, so the design's stated reason ("checkResolvedHost may wrap the call") is wrong. But the conclusion
  holds: `runGuarded`'s `Try` (`:245`) and `SqlConnectionProbe.test`'s `Try` absorb a throwing resolver into a
  `Left`, so a throwing resolver can be absorbed on two of the four paths. A buffer asserted on the test thread
  after `Await.result` cannot be absorbed. D1 holds.
- **D3.** Under mutation (c), the new spec resolves `localhost` through the recording resolver (permissive
  `isBlocked` gives `Allowed`), then `buildJdbcUrl` throws the same `SqlConfigRefusedException` inside
  `withTarget`. `intercept`, the message and the listener all stay green, and only the zero-calls assertion turns
  red. On the original spec (c) is green (the gap). D3 is right.
- **Trap 1 (denylist).** Correct: loopback under the real `isBlocked` gives `Disallowed`, which is a `Left` and
  keeps `isLeft` true. D1 plus D2 close it.
- **Mutation list D5 vs AC "each assertion fails on its own mutation".** (a)-(g) cover the refusal assertions. They
  do not cover two groups of existing assertions (see the Change Requests below).

### Verdict: REFUTE

### Change Requests

1. **The listener assertion (`accepted shouldBe List(sentinelPort)`, spec `:63-64`) has no mutation in D5, and its
   natural mutation dials a public address on the ORIGINAL spec.** No single mutation in (a)-(g) reaches a dial:
   `buildJdbcUrl` always throws for `oracle` first. The only way to turn this assertion red is (c) together with a
   (d) whose `case other` returns a real driver URL (for example `jdbc:mysql://host:port/db`; `connectionProperties`
   `case _` attaches the MySQL factory). Under the original spec that combination resolves to `93.184.216.34`, and
   the permissive `isBlocked` allows it, so the driver dials the public internet. Revise D5 and tasks 1.1/3.1 to:
   - (a) add a mutation (h) = (c) + (d-mysql-URL), run on the NEW spec only, recording that the listener assertion
     (and the zero-calls assertion) turns red against the loopback listener;
   - (b) state that (h), and any combination that gets past both `validateConfigShape` and `buildJdbcUrl`, must
     never be run on the original spec, and record "not run: would dial 93.184.216.34" in the original column;
   - (c) say in D1 that loopback is chosen so that the listener can observe a regression dial. This is what gives
     the listener assertion its meaning.
2. **The accept assertions are not in the ledger.** The AC says *every* existing assertion still fails on its own
   mutation. That includes `accept dialect postgresql|mysql` and `accept database 'app'|'my-db_1.x$'|'A1'`, whose
   `cfg` changes under D4 (the default host). Add a minimum mutation for each (for example drop `mysql` from
   `supportedDialects`, and tighten `databasePattern` to exclude `$`/`.`/`-`), or explicitly scope them out in D5
   with the reason that D4's host change cannot affect `validateConfigShape`. Tasks 3.2 then has to say which.

### Non-blocking notes

- D1's rejection rationale should be corrected: `checkResolvedHost` does not wrap the call. The absorbers are
  `runGuarded`'s `Try` and `SqlConnectionProbe.test`'s `Try`.
- Use a thread-safe buffer (for example `ConcurrentLinkedQueue`). `execute`/`testConnection` call the resolver on
  the `ExecutionContext` thread. `Await.result` gives happens-before, but a concurrent collection removes the
  question.
- For D2, consider also pinning the sub-branch per host: `contains a disallowed character` for the five charset
  hosts, and not that for `h:5432` and `h\n`. Then mutation (e) is visibly the charset's own mutation, rather than
  showing green only because the round-trip still refuses (which is correct, but reads as a non-red in the ledger).
- Design trap 2's `h\n` analysis is correct (Java `$` matches before a final line terminator).
