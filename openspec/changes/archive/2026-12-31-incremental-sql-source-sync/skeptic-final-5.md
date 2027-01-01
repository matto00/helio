## Skeptic Report — final gate (round 0, skeptic-final-5.md)

Reviewed: `685033042d36a5c077bcd9b7affd4da410f8264c`. A short re-review of one line. Final review 4 confirmed the whole change at
`c130e8976`; its reason was that numbers from a database are checked for size before they are converted. I did not review that part again.

### What changed since final review 4

- `git diff c130e8976 HEAD -- . ':!openspec'` is one added line in `EmptyClusterList.scala`:
  `connectors("SqlSyncCursorTypeSpec") -> Entry(NoHelioSchema)`.
- In `openspec`, only `evaluation-8.md` and `skeptic-final-4.md` were added. No application code, spec or schema changed. The worktree was clean.

### Is the entry right, or should the spec use the prepared copy?

The entry is right.

- The list's rule: a class may use the copy only if the first thing it does to its cluster is a complete migration of database `postgres`. This spec never
  migrates. It starts a server and makes ten domains, one table and one role of its own, then reads them through the sync's SQL read.
- It plays the role of a customer's database, not Helio's own. The neighbouring connector specs that do the same are listed with the same reason.
- The reason given is the true one of the three: the spec stages no migration and uses no other role or database to migrate.
- Its last test takes a right away on the server's catalogue for everybody. That belongs on a server the class owns alone, which it has and closes.
- It calls only `startEmpty`, so it needs no second reason (`alsoCopies`).

### Can the list check still fail?

Yes, in both directions. `EmptyClusterGuard` and its spec are not changed by this line.

- Missing entry: seen red on the real tree. The full run on `7187c0bb0` failed with "SqlSyncCursorTypeSpec.scala calls startEmpty and is not in
  EmptyClusterList". The line names that one file and no pattern, so it lets nothing else through.
- Stale entry: the guard reports every listed file without a `startEmpty` call, a deleted or renamed file included, and a planted case in its spec asserts this.
  The real-tree test runs the same function over all test sources, comments removed.

### Runs

- By me, on this head: `EmptyClusterGuardSpec`, 5 tests, 5 passed, 0 cancelled, exit status 0, the scan of the real tree included.
- Recorded, read from the log: full backend suite on `7187c0bb0`, 17,450 passed, 1 failed (the missing entry), 27 cancelled.
- Recorded, read from the log: after the line, 6 suites with 274 tests, 0 failed, `SqlSyncCursorTypeSpec` and `EmptyClusterGuardSpec` among them.
- Not run, by instruction: a second full suite, the other gates and the random spot check of a recorded gate. The recorded full run is therefore a failed one
  on the code before this line; its single failure is the one shown fixed above.

### Acceptance criteria

Nothing here touches them. The tracing in final reviews 2 to 4 stands.

### Verdict: CONFIRM

### Non-blocking notes

- None.
