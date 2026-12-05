# HEL-1943: MySQL/MariaDB SQL sources: a CALL to a procedure with its own transaction control can still write

## Description

HEL-547 added a read-only guard for SQL sources. Every guarded query now runs in a read-only transaction that the server enforces. On MySQL and MariaDB, one gap remains: a query that calls an existing stored procedure with `CALL` can still write, if that procedure does its own transaction control (`COMMIT; START TRANSACTION READ WRITE; …`). HEL-547's final skeptic proved this on a live server.

This is not a regression. `CALL` is accepted by design on MySQL, and it already ran under autocommit before HEL-547. PostgreSQL refuses it.

## Acceptance criteria

* Decide, with options and a recommendation for the owner, between two approaches:
  * refuse `CALL` on mysql and unknown dialects (a deviation from backward compatibility);
  * keep `CALL` and rely on least-privilege roles, so the source's role has no EXECUTE on writing procedures. That guidance belongs in HEL-534's role guide.
* If `CALL` is refused: write a red-first test, a mutation, and a live check on MariaDB. Disclose the deviation in the PR.
* If `CALL` is kept: make the role guide name stored-procedure EXECUTE explicitly, and state the risk where SQL sources are documented.
* Correct the claim in `openspec/changes/archive/2026-12-01-shared-readonly-sql-guard/design.md` (Risks: "Side-effecting functions in SELECT, CALL → server read-only txn (D6) refuses writes"), since it does not hold for `CALL` on mysql. Fix any spec that repeats it.
* Add a test pinning the connection probe's mapping from `SqlQueryRefusedException` to its specific message. Today, removing that mapping falls back to the generic "SQL connection failed" and no test fails.

## Agent notes

* HEL-547 merged as 7b07fac3d (PR #1333). The final skeptic's live CALL proof and the triage are in `.concertino/runs/HEL-547/evidence/` (live proof: `scratch/skeptic-final-7/live-maria-v10.txt`).
* Other residual risks already disclosed in PR #1333: pg `COPY TO` / MariaDB `INTO OUTFILE` (lexer plus roles), `lo_export` / `dblink_exec` (roles only), TiDB or MySQL below 5.6.5 failing closed.
* Related: HEL-534 (pooling and least-privilege role guide) — merged as 589d0efa8; `docs/sql-source-roles.md` already names EXECUTE on writing procedures and lists mysql CALL under Residual risks.
* Owner ruled standalone on 2026-12-02.
