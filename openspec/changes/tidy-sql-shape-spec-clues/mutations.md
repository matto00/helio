# Mutation proof (HEL-2123)

Production mutations (`SqlConnectorDriver.scala`), one at a time, each reverted; full spec file each run. Evidence: `red-before.txt` (original spec), `after.txt` (new spec). All mutations stay on the never-dial side.

| Mutation | Original spec | New spec |
| --- | --- | --- |
| M1 `checkConfigEgress` returns `Right(())` | 1 failed: `scala.MatchError: Right(()) (of class scala.util.Right)` -- no host | 1 failed (host loop): `host 'a?b': expected an Invalid-host refusal, got Right(())` |
| M2 `execute` Left -> "mutated" | combined test fails at the execute assertion | only the execute test fails: `"mutated" did not include substring "Unsupported SQL dialect 'oracle'"` |
| M3 `testConnection` Left -> "mutated" | combined test fails at the testConnection assertion | only the testConnection test fails: `"mutated" did not include substring "postgresql, mysql"` |
| M4 M2 + M3 | 1 failure (execute only); the testConnection defect hidden | 2 failures, one per test, each with its own message |
| M5 `execute` returns `Right(Seq.empty)` for oracle | `scala.MatchError: Right(List())` at :89 | execute test only: `expected execute to refuse the dialect, got Right(List())` |

Divergences from design D3: none. All five behaved as predicted. Skeptic note 1 honoured: the original MatchError does print the value; what it lacks is the host.
