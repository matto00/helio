## Auditor Report

### Condition 1-3 (check-merge-readiness.sh)
- exit 6: BASE-MOVED base=adf06228ab6535fe1ca00533536636f58f963098 head=3762f30d3f76fa6b1a7eefda303e7dd4323b4e9f missing=1
- adf06228a HEL-1026 Keep every table's overflow inside its own scroller, and guard all of them (#1526)
- rebase needed: merge origin/main into the branch (never git rebase), let CI run, then audit again

### Condition 4
- Not traced: the base moved before the audit could proceed.

### Verdict: BASE-MOVED

### Reason
Branch lacks one base commit (#1526). Orchestrator merges origin/main into the branch, lets CI run, re-invokes the auditor. No Flyway migration in the diff.
