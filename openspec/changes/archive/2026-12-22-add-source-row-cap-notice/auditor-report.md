## Auditor Report

Audited head: dc3f2e62e362fd94ba27649bc747188858ca1db6

### Condition 1–3 (check-merge-readiness.sh)
- Exit 6, BASE-MOVED, quoted verbatim:
  - `BASE-MOVED base=cf912ba6a9b90cb547eccf704545576e95d6077d head=dc3f2e62e362fd94ba27649bc747188858ca1db6 missing=1`
  - `cf912ba6a9b90cb547eccf704545576e95d6077d HEL-2222 Group, join and de-duplicate by cell value without going quadratic on same-hash values (#1562)`
  - `rebase needed: merge origin/main into the branch (never git rebase), let CI run, then audit again`
- The script checks the base first, so CI, mergeability, gate and protected-path conditions were not read.

### Condition 4 (acceptance criteria, traced cold)
- Not traced. The branch does not contain the current base, so the trace would describe a head that cannot merge. Re-audit after the base is merged in and CI has run.

### Verdict: BASE-MOVED

### Reason
- origin/main gained HEL-2222 (#1562, cf912ba6a) after the branch's last merge from main (f8710c47f). The orchestrator must merge origin/main into the branch, let CI run on the result, and re-invoke the auditor. The evaluator and final-gate skeptic verdicts may then need re-review if the merge touches reviewed source (the script will say STALE if so).
- Nothing was merged or modified.
