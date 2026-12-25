## Skeptic Report: final gate, round 2

Reviewed at `c9d47e440fce54d30fd6850cb394eb1102e13f86`, base `6f3ac786c23fb7e140d53b4ec284b85da5b6619a` (resolved live). Backend only, so no UI review.

### What I verified (with evidence)

- **Difference since `8d73d52aa`.** Outside the change folder: one comment, one README paragraph and one test. No production behaviour changed.
- **Fresh run:** 14 suites, 155 passed, 0 failed, 0 canceled: the six new specs and the driver error, cancel, host seam, TLS and `SqlConnectorSpec` specs
  (`connect-deadline/skeptic-final-2/specs.txt`, kept with the run's evidence).
- **Full suite.** Not run again. The eight saved outputs for `8d73d52aa` add up to 15,464 passed, 0 failed, 26 canceled.
- **AC1, AC2.** `SqlConnectorDriver.connect` is the only place a source connection is opened. The engine's one SQL read gets 30 s; the connection test, inference, refresh and source preview get
  15 s. The stall specs cover both databases, and `red-run/red.txt` shows 66 run, 66 failed before the change.
- **AC3.** The connect stays on the calling thread, and the rows claim is settled after the blocking body. Success and expiry are decided under one lock.
- **AC4.** Address, port and predicate checks are unchanged, and `loginTimeout` is still 0.
- **AC5.** No driver or socket timeout is set. A query longer than the connect limit succeeds on new and reused connections.
- **AC6, AC7.** Complete logins pass for MySQL LDAP SASL (plain and TLS), `mysql_native_password` and `caching_sha2_password`, and for PostgreSQL password, md5 and scram. A complete Kerberos login has
  not been run; its request reaches the key server.
- **Changed test.** It checks that the connect has returned while the login step still runs. The saved run without the LDAP SASL class (`m12a-rerun.txt`) fails on that check.

### Points put to this review

- **The edited assertion** (`SqlDriverErrorGuardSpec`, "switch off no mysql login method"): accepted. The three settings that could switch a method off must still be unset, and
  `authenticationPlugins` must name exactly the two subclasses.
- **The three differences named in evaluation 2:** accepted. None changes a limit in production.
- **The login steps:** both subclasses run the driver's own step. The only new refusals are the iteration limit, the deadline and a full pool that reaches the deadline. The pools hold 64, 16 and 64 threads
  and are separate. The helper logs nothing, our messages are fixed texts, and the test that looks for the password in logs and exceptions passes.

### Verdict: CONFIRM

### Non-blocking notes

- `evidence-index.md` does not list `m12a-rerun`, which evaluation 3 cites.
- The rows listed at the end of `evidence-index.md` are still to be deleted at teardown.
