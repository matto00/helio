## Standing Constraints

## 1. Backend (test support)

- [x] 1.1 Copy the planning measurement raw output (scratch measure/*.txt) into this change; start measurements.md
- [x] 1.2 Add the same-run baseline helper to `RequestCpu` (design D1): interleaved pairs, same meter, figures printed on throw
- [x] 1.3 Remove `RequestCpu.BudgetMs`; keep `RequestCpu.scala` under ~400 lines

## 2. Tests

- [x] 2.1 Red first (R1): the new assertions on the pre-HEL-2221 tree (c7a0af5c9), all 12 probes reached (six through a temporary test copy); commit raw output as .txt. The static-columns probe has no CPU red there (ratio 0.55, driver ruling `keep-with-r2-only`): its red is the 201-for-400 status, and R2 proves the CPU assertion
- [x] 2.2 Red (R2): one mutation per probe on the current code (M2, M3, slow refusal); commit raw output; revert
- [x] 2.3 Move DraftSaveSameHashSpec to the baseline comparison and add its warm-up request (D4)
- [x] 2.4 Move DraftPreviewSameHashSpec (2 probes) to the baseline comparison
- [x] 2.5 Move ProposalSameHashRoutesSpec (1 probe) to the baseline comparison
- [x] 2.6 Move StepSameHashRoutesSpec (4 probes) to the baseline comparison, one baseline series per probe (no shared series: a request between baseline and request would break D1)
- [x] 2.7 Move SourceSameHashRequestRoutesSpec (4 probes) to the baseline comparison, one baseline series per probe (no shared series)
- [x] 2.8 Green run of all five specs plus RequestNameLimitsSpec, idle; commit raw output
- [x] 2.9 Check D2 (every green <= 0.6, every R2 > 0.8 on the CPU assertion, every pre-fix >= 1.6); escalate if a probe misses. Met: green maximum 0.33, R2 minimum 1.20, pre-fix minimum 2.77, and the static probe's pre-fix exception (driver ruling `keep-with-r2-only`)
- [x] 2.10 Loaded run (D6): the five specs beside a second forked JVM, both nice -n 19; commit raw output. Done with four nice -n 19 busy-loop processes instead of a second sbt JVM (see measurements.md)
- [x] 2.11 Write measurements.md (green, loaded, pre-fix ratios per probe) and mutations.md (one row per probe)
- [x] 2.12 Run the `com.helio.api.routes.pipelines` and `com.helio.api.routes.sources` packages in shards; report HEL-2249 overlap if seen. Seen: `DataSourceRoutesRowsAppendSpec` fails in the sources package run (HEL-2249); no shared cause with this change
- [ ] 2.13 After the PR exists: copy the CI ratios and backend leg wall times of two attempts into measurements.md; check D2's green rule
