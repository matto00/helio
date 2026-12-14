# Mutations (HEL-2122)

Each mutation was applied to the finished fix, the named spec run, and the mutation reverted. Evidence from the JUnit XML of each run.

| Id | Mutation | Spec | Result |
|----|----------|------|--------|
| M1 | Guard moved after the claim: `runGuarded` = `claimedRead(...).map(r => SqlQueryGate.refusal(config).fold(r)(e => Left(e)))` | `SqlGuardBeforeClaimSpec` | RED: (a), (b), (c), (f), each `4000 ms was not less than 2000 ms` (message right, but only after the claim wait); (d), (e) green |
| M2 | Site-1 early check deleted (`runGuarded` = `claimedRead(...)` only) | `SqlGuardBeforeClaimSpec` | RED: (a), (b), (c), (f), (e): busy Left instead of the guard message / `SQL execution failed` / parity |
| M3 | `Try` dropped in `SqlQueryGate.refusal` (`Success(...)` in place of `Try(...)`) | `SqlGuardBeforeClaimSpec` | RED: (f) only, `NullPointerException ... "query" is null` propagated instead of `Left("SQL execution failed")` |
| M4 | Site-2 pre-check removed (`refusedSqlRoot = None`) in `InProcessExecutionBackend` | `SqlGuardBeforeRunClaimSpec` | RED: (g) `4002 ms was not less than 2000 ms` (the run waited out its group-claim budget); (h), (i) green |

Note: a first M3 attempt (`Success(...)` without an ascription) did not compile (`Failure` pattern unreachable); the compiling form is the one recorded.
