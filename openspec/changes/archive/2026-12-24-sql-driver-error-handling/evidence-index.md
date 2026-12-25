## Evidence index

Whole runner output is kept with the run's evidence, not in the repository.

| Run | Result |
| --- | --- |
| Red, connect cases | 6 of 6 failed |
| Red, open-connection cases (corrected spec; the first run was void for its pooled cases) | 22 of 22 failed |
| Every SQL spec, `SourceRowsSqlSpec`, `ConnectionTestFailureWireSpec` | 55 suites, 923 passed, 0 failed, 2 canceled (gated measurements) |
| Full backend suite, on the final production code | 1406 suites, 15232 passed, 0 failed, 25 canceled |
| Mutations, one saved run each | 24 runs: 23 red, 1 equivalent (its driver calls already hold their own errors) |
| Running backend | connection test, inference, refresh, preview and run answered with the usual error texts |
| MySQL directory login, three TLS cases | connected |

The two later-cancel cases and the connect cases raised from the connect-time predicate are guards: they were added after the fix or pass
before and after.
