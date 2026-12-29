## REMOVED Requirements

### Requirement: Spark joins use the same naming
**Reason**: The Spark execution path was never used and is removed. The in-process engine is the only path that joins, and the remaining requirements cover it.
**Migration**: None. No pipeline ran on Spark.
