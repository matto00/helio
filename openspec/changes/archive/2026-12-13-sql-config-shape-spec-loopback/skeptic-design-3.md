## Skeptic Report — design gate (round 3, skeptic-design-3.md)

Reviewed HEAD 33ca086cb7a7d7080510400448a3464b86378ab5 (the change dir is untracked). I checked each claim against the live code. I did not rely on the round-1 or round-2 reports.

### What I verified (with evidence)

- **Round-2 CR1 is resolved.** D3 now captures the connect outcome with `Try` and asserts in this order: (i) listener barrier, (ii) zero resolver calls, (iii) `Failure(SqlConfigRefusedException)` with `postgresql, mysql`. D5a and tasks 2.1 and 3.1 match. The round-2 nit about `(?s).*` is folded into (b). The (i) and (j) per-case catch-all is in D5 and task 3.2.
- **Connect order.** `SqlConnectorDriver.scala:171` (`validateConfigShape`) runs before `:172` (`resolveConfigEgress`). `buildJdbcUrl` (`:74-81`) throws `SqlConfigRefusedException` with the same message for `oracle`. It is evaluated inside the `try` at `:177`, and `:178-182` rethrows it unchanged: `refusalInCauseChain` finds nothing, and `SqlTls.classify` does not match a config refusal.
  - So mutation (c) alone leaves (i) and (iii) green and turns (ii) red, as D3 says. On the original spec, (c) stays green on every assertion, which is the gap task 1.2 records.
- **Mutation (h) reaches the loopback listener and nothing else.**
  - `connectionProperties` (`:97-107`) sends any non-`postgresql` dialect to the `MysqlEgressSocketFactory` branch. `SqlTls.properties` (`SqlTls.scala:78-91`) has a `(_, mode)` case for any dialect, so it does not throw.
  - The pinned target is the resolver's `InetAddress.getLoopbackAddress`. The listener binds the same address (`AcceptRecordingListener.scala:62`), on `config.port = listener.port`.
  - `connectIsBlocked` defaults to the permissive `isBlocked`, so the dial happens. The listener accepts and closes each socket at once (`:23-28`), so the connection fails fast with a non-config exception. With D3's shape, (i) is the first red assertion.
- **`execute` and `testConnection` with the new resolver.**
  - `runGuarded` (`:228-251`) runs `ReadOnlySqlGuard.check("SELECT 1", "oracle")` first. For an unknown dialect it scans with both lexers (`ReadOnlySqlGuard.scala:79`) and passes, then calls `connect`.
  - `SqlConnectionProbe.test` (`SqlConnectionProbe.scala:20-42`) runs the guard, then `connect`, and passes `SqlConfigRefusedException`'s message through.
  - Under (a) or (c), the resolver is asked. Under the real denylist the loopback answer is `Disallowed`, so `msg1`/`msg2` become `Egress refused: ...` and the zero-calls assertion fails. Both turn red.
  - On the original spec the same mutations resolve `93.184.216.34`, which is `Allowed`, and `buildJdbcUrl` throws the same message, so the case stayed green. The redesign closes that gap.
  - `runGuarded`'s `Try` at `:245` absorbs a throwing resolver, so D1's argument against a throwing resolver holds.
- **D2 branch pins** (`ContentSourceEgressOps.scala:124-145`, pattern at `ContentSourceSupport.scala:120`).
  - `a?b`, `a/b`, `a#b`, `u@h` and `a b` each contain a character outside `[A-Za-z0-9.\-:\[\]]`, so `contains a disallowed character` is the right pin.
  - `h:5432` passes the charset. The multi-arg URI constructor brackets it as IPv6, which fails to parse, giving `Invalid host: 'h:5432'`.
  - `h\n` passes the charset because `findFirstIn` with `$` matches before a final line terminator. The URI parse then rejects the `\n`, giving `Invalid host: 'h\n'`.
  - `checkConfigEgress` (`SqlConnectorDriver.scala:130`) adds the `Egress refused: ` prefix, so `Egress refused: Invalid host:` is correct for all seven hosts.
  - Under (e), the five charset hosts move to the round-trip or URI branch, and the sub-branch assertion turns red. Under (f) or (g), the resolver is asked and the result is `Disallowed`. `isLeft` stays true, but the zero-calls and prefix assertions turn red. Trap 1 is closed.
- **D5a and standing constraint C1 cover every original-spec mutation that could dial.**
  - On the original spec, every single mutation in (a)-(g), (i) and (j) is stopped either by `validateConfigShape` or by `buildJdbcUrl`'s `case other`.
  - Only (h), or a similar combination, gets past both, and it is barred from the original spec.
- **AC coverage.** AC1 (loopback or `.invalid`): D1, D4 and task 2.4. AC2 (assertions pass and fail on their own mutation): D3, D5 and tasks 1.1, 3.1 and 3.2.
- **Scope.** The change touches one spec file (88 lines today), and task 3.3 confirms the diff. No placeholders, TODOs or deferred decisions.

### Verdict: CONFIRM

### Non-blocking notes

- D5 (j)'s examples do not cover `accept database 'A1'`. j2 (require an upper-case letter) and j3 (require a digit) both accept `A1`, and j1 does not touch it. The catch-all in D5 and task 3.2 already makes the executor add a variant, for example a pattern that excludes digits or requires a lower-case letter. The sentence "each accept database case is refused by its own variant" is not literally true of the listed examples.
- The `checkConfigEgress` loop can share one recording buffer across its seven hosts or use one per host. Either works. Asserting it is empty after each host makes the failure message name the host that leaked.
- In the connect case, if a regression ever returned `Success(conn)`, the captured connection would not be closed. In practice nothing on loopback completes a MySQL handshake, so this is harmless.
