## Auditor Report

Audited head: bca64a51229f570c281543595de0221b184823dd

### Condition 1-3 (check-merge-readiness.sh)
- Exit 6, BASE-MOVED (script output verbatim):
  - `BASE-MOVED base=8ba6580176b7da820fcb1cdadbc16a4ea494bbe5 head=bca64a51229f570c281543595de0221b184823dd missing=1`
  - `8ba6580176b7da820fcb1cdadbc16a4ea494bbe5 HEL-2184 Split the source-detail spacing e2e per theme so each test fits its budget (#1549)`
  - `rebase needed: merge origin/main into the branch (never git rebase), let CI run, then audit again`

### Condition 4 (acceptance criteria, traced cold)
- Not traced: the script exits on the base check first, and a moved base means CI has not tested the branch combined with the current base. No merge attempted.

### Verdict: BASE-MOVED

### Reason
origin/main gained one commit (HEL-2184, 8ba658017, an e2e spec split) after the last base update. The orchestrator must merge origin/main into the branch (base update 2 of 3), let CI run, and re-invoke the auditor. The new base commit touches an e2e spec, not backend code.
