# Evidence index

Raw files are under `.concertino/runs/HEL-2256/evidence/connect-deadline/` (not committed), except the red run in `red-run/red.txt`.

## Red first

`red-run/red.txt`: the two stall specs on unchanged production code. 66 tests run, 66 failed, each still running after 3.5 s.

## Green

- `after-merge-sql.txt`: on the head with main merged in, the new specs and the SQL specs beside them, 495 run, 495 passed, 2 canceled, 45 suites.
- The evaluator's full backend suite on `8d73d52aa` (main merged in; only a comment, a README paragraph and one test changed after it): 15,464 passed, 0 failed, 26 canceled. It includes every SQL spec.
- `green-final.txt`: earlier, the same without `SqlConnectorSpec` (its file name differs from its class name, so the filter missed it; the
  full suite below ran it), 482 run, 482 passed, 2 canceled (the two opt-in measurements of
  `SqlReadHeapSpec`, each gated on an environment variable that was not set), 44 suites.
- `shard0.txt` to `shard7.txt`, `full-status.txt`: the full backend suite on `bcefad57a`, 15,331 run, 1 failed, 25 canceled. The
  failure is `SqlHostSeamSpec`, `BindException`: it binds one port on two loopback addresses without a retry; neither it nor its
  listener is changed here. `hostseam-rerun.txt`: that spec alone, 10 run, 10 passed.

## Mutations

Each name has `<name>.txt` (whole runner output) and `<name>.diff`. All ran with the implementation of `bcefad57a`. The diffs from
`m14` to `g6` also show one line-break difference in `SqlConnectorDriver.scala` left by an earlier revert; it was restored afterwards.

| Name | Mutation | Red spec(s) | Failed tests |
| --- | --- | --- | --- |
| m01-hold-ignores-expired | `hold` ignores expiry | SqlConnectSocketsSpec, SqlConnectDeadlineConnectSpec | 3 |
| m02-hold-throws-socketexception | `hold` throws `SocketException` | SqlConnectSocketsSpec | 1 |
| m03-expire-closes-after-success | `expire` still closes after success, timer kept | SqlConnectSocketsSpec, SqlConnectDeadlineOpenConnectionSpec (long query) | 3 |
| m04-late-connection-returned | a late connection is returned | SqlConnectSocketsSpec, SqlConnectDeadlineConnectSpec | 2 |
| m05-tls-before-deadline | TLS classified before the deadline | SqlConnectDeadlineConnectSpec | 1 |
| m06-logintimeout-nonzero | `loginTimeout` 10 | the guard, rebinding, host seam, socket factory and driver error guard specs | 37 |
| m07-claim-released-at-deadline | a timer releases the rows claim | SqlConnectDeadlineConnectSpec | 1 |
| m08-lookup-timeout-as-failure | a lookup timeout returned as a `Failure` | SqlConnectDeadlineLookupLoginSpec | 7 |
| m09-pooled-check-outside-deadline | the pooled host check outside the deadline | SqlConnectDeadlineLookupLoginSpec | 1 |
| m10-deadline-left-for-body | the thread-local set around the query body | SqlConnectDeadlineConnectSpec | 1 |
| m11-authentication-plugins-removed | `authenticationPlugins` removed | SqlDriverErrorGuardSpec, both login specs | 5 |
| m12a-ldap-plugin-off | LDAP SASL class left out | SqlDriverErrorGuardSpec, both login specs | 4 |
| m12b-kerberos-plugin-off | Kerberos class left out | SqlDriverErrorGuardSpec, SqlConnectDeadlineLookupLoginSpec | 2 |
| m13a-ldap-in-disabled-list | LDAP SASL named in a disabled list | SqlDriverErrorGuardSpec, SqlConnectDeadlineLoginSpec | 7 |
| m13b-kerberos-in-disabled-list | Kerberos named in a disabled list | SqlDriverErrorGuardSpec, SqlConnectDeadlineLookupLoginSpec | 2 |
| m14-iteration-cap-removed | no iteration cap | SqlConnectDeadlineLoginSpec | 1 |
| m15-one-shared-pool | both login methods on one pool | SqlConnectDeadlineLoginSpec | 2 |
| m16-queued-step-not-removed | an expired queued step is not removed | SqlConnectSocketsSpec, SqlConnectDeadlineLoginSpec | 2 |
| m17-engine-entries-on-15s | engine reads on 15 s | SqlConnectDeadlineConnectSpec | 1 |
| g1-cap-lowered | cap 1,000 (guard: complete LDAP logins) | SqlConnectDeadlineLoginSpec | 4 |
| g2-timer-fires-at-once | sockets expired at once (guard: password logins, long query, no delay of others) | SqlDriverErrorGuardSpec, login and open connection specs | 14 |
| g3-login-step-not-run | the driver's step not run (guard: logins, request reaches the key server) | both login specs | 5 |
| g4-opener-under-one-lock | connects behind one lock | SqlConnectDeadlineOpenConnectionSpec | 1 |
| g5-every-failure-is-the-deadline | every failure reported as the deadline (guard: certificate failures) | SqlTlsPostgresSpec, SqlTlsMysqlSpec, SqlConnectDeadlineConnectSpec | 10 |
| g6-socket-refused-after-success | later sockets refused after success (guard: query cancel) | SqlHostSeamCancelSpec, SqlHostSeamMysqlCancelSpec, SqlDriverErrorCancelSpec, SqlConnectSocketsSpec | 7 |

`m12a-rerun` repeats m12a after the expired LDAP SASL test was reworked in `SqlConnectDeadlineLookupLoginSpec`; that test fails.

The claim test of `SqlConnectDeadlineConnectSpec` was given the short connect limit before the mutations, so that m07 can be seen.

## Running backend (P6)

Lane database `helio_hel2256` (the backend's log names it), ports 7688 and 10595, with one local, uncommitted line in `ApiRoutes.scala`
admitting `127.0.0.1` (reverted). `p6-drive.txt`, `p6-silent-server.txt`, `p6-backend-deadline-lines.txt`, `p6-start.txt`.

| Call | Silent server | Lane database |
| --- | --- | --- |
| connection test | 15.1 s, `SQL connection failed` | ok |
| inference | 15.1 s, 502 `SQL execution failed` | schema returned |
| pipeline run | request answered 503 by the server at 20 s; run record `failed`, `Pipeline execution failed`, 30.0 s | 200, 1 row |

The silent server saw two connections per attempt: the PostgreSQL driver, on an `insecure` source, gives up on its TLS request after
5 s and tries again. Both fall under the one limit.

Rows created (`scripts/concertino/fixtures.sh` is not in this worktree, so they are listed here and not recorded):

- user `helio_hel2256/d702517f-5052-45bc-b3cd-abc1d9df86f3`
- data-source `helio_hel2256/c3919e8d-a790-41e3-8ebe-a3267c3b7977`, `helio_hel2256/66b5299d-ea40-4302-bd34-e7a1af139453`
- pipeline `helio_hel2256/a9cff22c-3fdf-4b56-8c6d-e78fbf563c67`, `helio_hel2256/59e343ec-c198-4bd6-af44-b16de1d3e0e0`
