## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed commit a934e02e35e82ab1e029b23745a100ae062ca0f8 against live base 7e0506f5b (it includes that main).

### What I verified (with evidence)

**Acceptance criteria**
- **A hung checkout is stopped and tried again, in every job: met, with the driver's recorded exceptions.** Both workflow
  files carry the limit (1000 bytes/s, 20 s) at workflow level. All 11 jobs of `ci.yml` and 4 of the 5 in `e2e-slow.yml`
  have one checkout each; the fifth, `nightly-result`, has none. None runs in a container, overrides the value or calls a
  reusable workflow. I ran the real action (its sha256 b604bf1c... equals the v7 file on GitHub, downloaded now):
  - server silent once: git gave up, waited 12 s, second fetch succeeded, exit 0 in 32.5 s;
  - server trickling 1 byte/s in the middle of the pack (not in the stored evidence): same, exit 0 in 37.5 s.
- **A real failure fails with a clear message: met.** Stored runs `refs stalls=99` and `refuse` end with exit 1, git's
  reason and `##[error]The process '/usr/bin/git' failed with exit code 128`. Read, not rerun.
- **Permissions and credentials: met.** The non-openspec diff is five files: two workflow files, `package.json`, two
  scripts. No permission, secret, token or checkout input line changes, and no other workflow file.
- **One shared setting, added time written down: met.** One `env` per file (driver ruling 1). The design states a healthy
  run of 0.3 s without and 0.2 s with the setting, and the cost of each stall case.

**Can an ordinary mistake get past the guard?** I ran 9 edits per workflow file in memory. Caught: block deleted, a second
top-level `env` added later, a key commented out, an expression as value, the block moved into one job, a `GITHUB_ENV`
write, a negative value, an empty value. Missed: a very large limit (note 1).

**Self-test on a busy machine.** Pinned to one CPU with two spinning processes: 4 of 4 green, 20 assertions each, no temp
directory left. The verdict rests on git's exit code and message; the 120 s cap is the only clock.

**Gates.** lint and format answered REUSED for this code. The spot check reran lint: `SPOT-CHECK PASS lint`. The five
`merged-*` records are reusable for this commit; I read their logs (20 assertions, 131 and 108 passed, two OK checks). The
merge commit's hook log shows 1448 and 14583 tests passed.

**Evidence.** The stored files match the scripts and my own runs. `green-guard.txt`, `red-guard.txt` and `mutations.txt`
show the older guard text ("above 0"); they predate commit b7059daa9, and `paused-node.txt` has the mutations on the new text.

### Verdict: CONFIRM

### Non-blocking notes
1. The guard has no upper bound for the byte limit. A mistyped huge value would cut off healthy slow checkouts. That fails
   loudly with git's message, so it is not the silent fault this ticket is about.
2. That GitHub's runner passes the setting to git is only seen after the push (driver ruling 4): the checkout step's log
   lists it under `env:`.
3. As ruled by the driver: a hang while connecting lasts 300 s and still uses up a 5-minute job, and the second download of
   the nightly `tickets` job is stopped but not retried.
