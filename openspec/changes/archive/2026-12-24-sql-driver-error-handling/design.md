## Context

Every SQL source connection is opened in `SqlConnectorDriver.connect`; every read runs its driver calls in `claimedRead`, and the
connection test in `SqlConnectionProbe.test`. Cleanup is the rollback, the closes, and the pool's reset and return. (Shortened public
version; the full design is kept with the run's evidence.)

## Goals / Non-Goals

**Goals:** ticket.md AC1 to AC6. **Non-Goals:** proposal.md's list.

## Decisions

**D1 One place turns driver errors into an ordinary failure.** New `SqlDriverCall`; its failure keeps the driver's error as its cause
and has a fixed, value-free message. Failures of the runtime itself (memory, stack) and interrupts pass through as today.

**D2 Where it is used.**
- **Boundary:** `claimedRead`, `SqlConnectionProbe.test`, and `connect` around the driver call.
- **Before the rows are complete, nothing swallows a driver error:** the read fails and the pool sees it.
- **Cleanup always runs to its end:** result, statement and connection close, abort, rollback, pool reset and return, the pool's liveness
  check and its sweep. A driver error there keeps the rows of a finished read, but the connection is not reused.

**D3 A failed connect closes its socket.** The two socket factories hand each socket they make to a small per-connect holder on
`ConnectTarget` (a defaulted field no guard decision reads). A failed connect of any kind closes them; after a success the holder drops
them, so an open connection and a later cancel are never touched. Resolution, denylist, pinning, predicate, port check, refusals,
thread-locals, the MySQL pin map and `loginTimeout=0` keep their code (AC5).

**D4 The cancel connection needs no code.** Both drivers hold any failure of it themselves. Guard tests keep that fact.

**D5 Login methods.** Every login method that works today keeps working (AC4).

**D6 What the user sees.** Exactly today's messages and statuses for a failed connection or read: "SQL connection failed" for the test,
"SQL execution failed" for inference, preview and refresh, "Pipeline execution failed" for a run. The cause goes to the server log
only. The rows claim is settled as for any other failure.

**D7 Order of classification in `connect`** stays: an egress refusal, then a TLS refusal, then the failure itself.

## Proof plan

P1 red first: a driver error at connect with both real drivers, and at each driver call on an open connection, pool and sweep included.
P2 guards of the drivers' own cancel behaviour.
P3 guards: runtime failures pass through; an open connection's socket is not closed; every working login method still connects.
P4 a mutation for each boundary, cleanup step and guard.
P5 every existing SQL spec without edits, then the full backend suite.
P6 a check against a running backend on the connection test, inference and a pipeline run.

## Planner Notes

- No gate-chain file is touched. The second part of HEL-2256 will extend D3's holder.
