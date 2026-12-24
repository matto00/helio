## 1. Backend

- [x] 1.1 Add the prefix table and matcher to `ContentSourceSupport`, use it in `isBlockedAddress`, update its doc comment (D1, D2)
- [x] 1.2 Re-check every REST read path against D4; add no code if all pass a limit

## 2. Tests

- [x] 2.1 Add `ContentSourceSupportBlockedRangesSpec`: both edges of every row, the IPv4-mapped form, the documentation ranges still allowed (D3, D5)
- [x] 2.2 Add rows for the new ranges to `SqlHostSeamBlockedClassesSpec` (both dialects)
- [x] 2.3 Add rows for the new ranges to `RestConnectorEgressGuardSpec`, including a refusal through a real `RestApiConnectorDriver` read
- [x] 2.4 Commit the raw red run of 2.1-2.3 as `red-run.txt` before task 1.1, end-to-end specs in a loopback-only network namespace (D5)
- [x] 2.5 Run the three prefix-length mutation runs of D5 on the pure spec only, check the expected red counts, save the raw output
- [x] 2.6 Run the full backend suite in shards
