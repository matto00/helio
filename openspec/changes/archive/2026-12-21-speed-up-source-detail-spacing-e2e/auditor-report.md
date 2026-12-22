## Auditor Report

Audited head: f8e2295f123d7fcfa66fabd824f4516bb2c1e419

### Condition 1-3 (check-merge-readiness.sh)
- Exit 6, BASE-MOVED (script output verbatim):
  BASE-MOVED base=44cef5165f3e2f9c3da2872630b87eeae40e32c2 head=f8e2295f123d7fcfa66fabd824f4516bb2c1e419 missing=1
  44cef5165f3e2f9c3da2872630b87eeae40e32c2 HEL-514 Google Sheets source: config UI with the read-only grant step, brand-aware create sites, and an MCP create tool (#1550)
  rebase needed: merge origin/main into the branch (never git rebase), let CI run, then audit again
- The script checks the base first, so CI, mergeability and gate conditions were not evaluated.

### Condition 4 (acceptance criteria, traced cold)
- Not traced: the base moved, so the head is not what will merge. Trace after the base is merged in.

### Verdict: BASE-MOVED

### Reason
origin/main gained 44cef5165 (HEL-514, #1550) after the last merge from main. The branch lacks it, so CI never tested the two together. The orchestrator must merge origin/main into the branch (never rebase), let CI run on the result, then re-invoke the auditor. No merge command was run.
