# Mutation ledger (HEL-2102)

Each mutation is temporary, applied to production source, run against the full spec file (27 tests), then reverted.
Raw original-spec summary: `red-original-spec-mutations.txt`. Final `git diff --stat -- backend/src/main` is empty.

| Mut | Change | Original spec | New spec |
| --- | ------ | ------------- | -------- |
| a | dialect check removed from `validateConfigShape` | red: 7 refuse-dialect cases; connect and execute cases GREEN | red: 9 = the 7 refuse-dialect cases + connect case (`List("localhost") was not equal to List()`, resolver asked) + execute/testConnection case (reached the egress guard). The last two were green before, red now |
| b | `databasePattern` = `(?s).*` | red: 11 refuse-database cases | red 11: every refuse-database case (evaluator run, `eval-mut-out/b.txt`: 16 succeeded, 11 failed) |
| c | `validateConfigShape` call removed from `connect` | GREEN (all 27): the gap | red: connect case at resolver-empty assertion (`List("localhost") was not equal to List()`, spec line 79); execute/testConnection case (egress refusal message instead of dialect message). Listener assertion passed, as designed |
| d | `buildJdbcUrl` `case other` returns a URL | red: buildJdbcUrl case | red 1: buildJdbcUrl case only (evaluator run, `d.txt`: 26 succeeded, 1 failed) |
| e | host charset pattern accepts everything | GREEN (all 27): the gap | red: URL-syntax case, `host 'a?b': ... does not round-trip through URI parsing did not include "contains a disallowed character"` |
| f | URI round-trip bypassed | red: URL-syntax case | red: URL-syntax case, `host 'h:5432': List("h:5432") was not equal to List()` |
| g | e + f | red: URL-syntax case | red: URL-syntax case, `host 'a?b': List("a?b") was not equal to List()` |
| h | c + d returning a real MySQL URL | not run: would dial 93.184.216.34 | red first at the listener barrier: `List(56896, 56900) was not equal to List(56900)` (the dial reached the loopback listener), plus execute case and buildJdbcUrl case. Dial exception (observed by the evaluator with a temporary outcome print in a scratch copy of the spec only, because the D3 order fails at the listener first; `eval-mut-out/h.txt`, line `EVAL-H outcome`): `com.mysql.cj.jdbc.exceptions.CommunicationsException`, cause `com.mysql.cj.exceptions.CJCommunicationsException`. The evaluator's own listener failure was `List(58490, 58502) was not equal to List(58502)` at spec line 78 |
| i1/i2 | drop mysql / postgresql from `supportedDialects` | red 9 / red 13 | i1 red 9: accept mysql, 6 refuse-dialect, connect case, execute/testConnection case (`i1.txt`: 18 succeeded, 9 failed). i2 red 13: accept postgresql, 7 refuse-dialect, 3 accept-database, connect, execute/testConnection (`i2.txt`: 14 succeeded, 13 failed) |
| j1 | pattern `[A-Za-z0-9]+` | red: accept 'my-db_1.x$' | red 1: accept 'my-db_1.x$' (`j1.txt`: 26/1) |
| j2 | pattern `[A-Z0-9_.$-]+` | red: accept 'app' (+3) | red 4: accept dialect postgresql/mysql, accept 'app', 'my-db_1.x$' (`j2.txt`: 23/4) |
| j4 | pattern `[A-Za-z_.$-]+` (no digits) | red: accept 'my-db_1.x$' and 'A1' | red 2: accept 'my-db_1.x$', 'A1' (`j4.txt`: 25/2) |
| k | `config.dialect.trim` | red: refuse dialect 'mysql ' | red 1: refuse dialect 'mysql ' (`k.txt`: 26/1) |

Rows b, d, i1, i2, j1, j2, j4, k on the new spec come from the evaluator's runs (cycle 1) on a throwaway detached worktree at HEAD,
logs in `/home/matt/Development/helio/.concertino/scratch/HEL-2102/eval-mut-out/<mut>.txt`. I read each log's `Tests: succeeded/failed`
line; the counts equal the original-spec column. The evaluator's `base.txt` is 27 succeeded, 0 failed.

Cases that were green before and red now: the connect/oracle case under (c) and (a); the execute/testConnection case under (a) and (c); the
URL-syntax case under (e) (and (g) by a different assertion than before).

Every mutation run on the new spec used a recording resolver answering loopback only, so none could dial a public address.
