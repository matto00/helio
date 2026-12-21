## Auditor Report

Audited head: 6cbe240fdfa1997036556ba782319a203b61807e

### Condition 1-3 (check-merge-readiness.sh)
- PASS (exit 0) at the audited head with base a7ba9e3e5.
- Later, merge-pr.sh exited 6: BASE-MOVED base=d8f5cd794360ad8fe6ae9d74d32b9a1ab4e45104 head=6cbe240f missing=1
  d8f5cd794 HEL-578 Object-storage format parsing: CSV, JSON, NDJSON and Parquet (#1541)
  rebase needed: merge origin/main into the branch (never git rebase), let CI run, then audit again

### Condition 4 (acceptance criteria, traced cold)
- Traced against the diff a7ba9e3e5...6cbe240 and the gate reports (evaluation-6 PASS and skeptic-final-3 CONFIRM on ce8cb2118; the only later commit adds those two reports). Driver, reader, types, guard "bigquery" dialect, payloads with write-only key, credential-delete and migration V167 are present with named specs. Not re-run by me.
- V167 check at the final fetch: highest version on origin/main is V165; no V167 file there.

### Verdict: BASE-MOVED

### Reason
origin/main moved to d8f5cd794 (HEL-578, #1541) after the audit. The branch lacks it. Not merged. The orchestrator must merge origin/main into the branch, let CI run, and re-invoke the auditor. Re-check V167 against origin/main then (HEL-578 may add migrations; at d8f5cd794 the top is V165).
