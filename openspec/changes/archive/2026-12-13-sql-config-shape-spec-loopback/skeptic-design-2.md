## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed HEAD 33ca086cb7a7d7080510400448a3464b86378ab5 (the change dir is untracked). I checked everything below against the live code, not against the round-1 report.

### What I verified (with evidence)

- **Round-1 change requests.** CR1: (h) was added, it is restricted to the new spec (D5a and standing constraint C1), and loopback is now justified by the listener (D1). CR2: (i) and (j) were added for the accept cases. The D1 rationale was corrected: `runGuarded`'s `Try` (`SqlConnectorDriver.scala:245`) and `SqlConnectionProbe.test` are the code that absorbs the exception. D2 now pins each host's sub-branch. All of these are present in design.md and tasks.md.
- **Which branch refuses each case today:**
  - `connect`: `validateConfigShape` (`:171`) runs before `resolveConfigEgress` (`:172`).
  - `execute` goes through `runGuarded` and `ReadOnlySqlGuard`, then `connect`. Its shape refusal comes back verbatim.
  - `testConnection` calls `SqlConnectionProbe.test` with `connect`.
  - `checkEgressHost` (`ContentSourceEgressOps.scala:124-145`) checks the charset first. If that passes, it checks `Invalid host: '<h>'` from the URI constructor, then the round-trip, and only then `checkResolvedHost`. The pattern is at `ContentSourceSupport.scala:120`. Every `Invalid` result becomes `Left("Egress refused: Invalid host: ...")` in `checkConfigEgress` (`SqlConnectorDriver.scala:128-133`). So the D2 prefix and the charset-or-URI split per host are correct.
- **D3 (mutation (c) alone).** With validation removed, the resolver is asked about `localhost`. Under the permissive `isBlocked` the result is `Allowed`. `buildJdbcUrl` (`:79-80`) then throws a `SqlConfigRefusedException` with the same message inside `withTarget`. The intercept and the message check stay green, and only the zero-calls assertion turns red. This is correct.
- **Trap 1 (denylist).** This is correct. Under the default `isBlocked`, a loopback answer is `Disallowed`, which is `Left`. D1 and D2 close it.
- **Mutation (h): the listener cannot hang.** `AcceptRecordingListener` (`testsupport/AcceptRecordingListener.scala:23-28`) accepts and closes each socket at once. The MySQL connect therefore fails quickly and does not wait for a greeting.
- **Mutation (h): what actually turns red. This contradicts D5a.** `connect`'s catch (`:176-181`) rethrows the driver's communications failure, or a `SqlTlsRefusedException` (`SqlTls.scala:18`). Neither one is a `SqlConfigRefusedException` (`SqlConnectorDriver.scala:30`, a final case class). In the current test shape (spec `:57-64`), `intercept[SqlConfigRefusedException]` fails first and ends the test. The listener assertion (`:63-64`) is never evaluated. A zero-calls assertion placed "after the call" (D1) is never evaluated either.
  - Making (h) dial at all also requires `resolveConfigEgress` to run, because an unpinned connect fails closed (HEL-2088). So any mutation that turns the listener red also turns zero-calls red.
  - As written, the listener assertion is never seen to fail on any mutation. The AC ("each [assertion] still fails on its own mutation") cannot be shown for it, and D5a's sentence "the listener and zero-calls assertions turn red" is false.

### Verdict: REFUTE

### Change Requests

1. **Restructure the `connect` case so mutation (h) reddens the listener assertion itself, and correct D5a.** Revise D1, D3 and D5a, and tasks 2.1 and 3.1, to state the following:
   - The connect case captures its outcome instead of intercepting inline, for example `val outcome = Try(SqlConnectorDriver.connect(...))`.
   - It then asserts in this order:
     - (i) the listener barrier `accepted shouldBe List(sentinelPort)`;
     - (ii) the resolver-calls buffer is empty;
     - (iii) `outcome` is a `Failure` of `SqlConfigRefusedException` whose message includes `postgresql, mysql`.
   - Alternatively, use ScalaTest `Checkpoints` so that all three are reported together.

   With this shape:
   - (h) is red at (i). That is the listener's own mutation, and it is recorded in the ledger as the failing assertion.
   - (c) is red at (ii) only.
   - A mutation that throws a different exception without dialing is red at (iii) only.

   D5a must stop claiming that the listener assertion turns red under the current intercept-first shape. If the planner prefers to keep intercept-first, the design must instead say plainly that the listener assertion is never observed failing on its own mutation, and give the reason. The AC then needs an escalation, not silence.

### Non-blocking notes

- D5's "minimum mutations" do not turn every accept and refuse case red on its own. The executor has to add mutations, and task 3.2 already requires the ledger to show this:
  - (i) leaves `accept dialect postgresql` green.
  - (j) leaves `accept database 'app'` and `'A1'` green.
  - (b) with `.*` leaves `refuse database app\n` and `app\r\n` green. In Java `String.matches`, `.` does not match line terminators, so their own mutation needs `(?s).*`, or (b) with `.+` and DOTALL. With `.+`, `""` also stays refused.
- (h) on the new spec will also produce a TLS-classified or communications exception. Record which one it is in the ledger. It is harmless either way.
- `execute` acquires a `SqlRowsClaim` from the shared pool before `ReadOnlySqlGuard`. This is unchanged, but under a busy pool the `msg1` assertion would see the busy message. That risk already exists today and is out of scope.
