## Auditor Report

Audited head: 303360f8fff53af7765f9a6d548a0683d5fdb9f0

### Condition 1–3 (check-merge-readiness.sh)
- Exit 6:
  BASE-MOVED base=9b00c201968f2ceabaad9fbd7d4e47fbc6b0e7d1 head=303360f8fff53af7765f9a6d548a0683d5fdb9f0 missing=1
  9b00c201968f2ceabaad9fbd7d4e47fbc6b0e7d1 HEL-2171 Drop a deleted panel's unsaved edits so other panels still save (#1520)
  rebase needed: merge origin/main into the branch (never git rebase), let CI run, then audit again

### Condition 4 (acceptance criteria, traced cold)
- Not traced: the base moved, so the branch is not mergeable and a trace would describe a head that must change.

### Verdict: BASE-MOVED

### Reason
The base contains HEL-2171 (#1520, 9b00c2019), which the branch lacks. HEL-2171 touches the frontend panels state and possibly batch update, so the orchestrator must merge origin/main into the branch, let CI run on the result, then re-invoke the auditor. Nothing was merged.
