## Auditor Report

Audited head: 1b17777c5c1506327896d19df272ea21a068f49f

### Condition 1-3 (check-merge-readiness.sh)
- Exit 6:
  BASE-MOVED base=44cef5165f3e2f9c3da2872630b87eeae40e32c2 head=1b17777c5c1506327896d19df272ea21a068f49f missing=1
  44cef5165f3e2f9c3da2872630b87eeae40e32c2 HEL-514 Google Sheets source: config UI with the read-only grant step, brand-aware create sites, and an MCP create tool (#1550)
  rebase needed: merge origin/main into the branch (never git rebase), let CI run, then audit again

### Condition 4 (acceptance criteria, traced cold)
- Not traced: the base moved, so the branch cannot merge as is. The trace belongs to the re-audit after the merge from main and a CI run.

### Verdict: BASE-MOVED

### Reason
origin/main gained one commit the branch lacks (HEL-514, #1550). The orchestrator must merge origin/main into the branch (never rebase), let CI run on the result, and re-invoke the auditor. No merge was attempted.
