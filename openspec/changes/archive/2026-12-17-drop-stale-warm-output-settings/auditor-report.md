## Auditor Report

Audited head: bc08432f00a619c0c1f126ba56b43e6bbf7c1b45

### Condition 1-3 (check-merge-readiness.sh)
- Exit 6, BASE-MOVED (script output verbatim):
  BASE-MOVED base=28643d0cdb778ce6da9648eebe922bc1b206c55d head=bc08432f00a619c0c1f126ba56b43e6bbf7c1b45 missing=1
  28643d0cdb778ce6da9648eebe922bc1b206c55d HEL-1025 Readable REST connection-test errors, no raw response body in the UI (#1525)
  rebase needed: merge origin/main into the branch (never git rebase), let CI run, then audit again
- CI, mergeability, gate chain and protected paths were not evaluated (the base check runs first).

### Condition 4 (acceptance criteria, traced cold)
- Not traced: the branch is not mergeable until the base is merged in and CI re-runs. The trace belongs to the re-invocation against the new head.

### Verdict: BASE-MOVED

### Reason
The base branch has one commit the branch lacks (28643d0cd, HEL-1025). The orchestrator merges origin/main into the branch, waits for CI on the result, re-runs the stale-gate check (the merge may change reviewed source paths) and re-invokes the auditor. No merge was attempted.
