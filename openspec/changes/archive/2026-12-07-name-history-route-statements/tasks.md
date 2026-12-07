## 1. Backend (test support)

- [x] 1.1 Write the unit spec for the label function and the multiset diff helper (real SQL strings; extra label named in the failure message; missing label named); run it red and commit the red output as .txt
- [x] 1.2 Add the SQL-text label function and diff helper in `com.helio.testsupport`; verify the unit spec from 1.1 passes
- [x] 1.3 Add a recording variant to `CountingDataSource` (labels per counted execute, SQL kept from prepareStatement or the execute argument) keeping `wrap(ds, counter)` unchanged; verify `DashboardListStatementCountSpec` and `PipelineContextAnalyzeQueryCountSpec` still pass unmodified

### Tests

- [x] 2.1 Print the observed labels plus raw SQL prefixes for both history routes once and save them as evidence; verify each is a real statement of the route
- [x] 2.2 Replace `AuthenticatedBound`/`PublicBound` with named expected-statement lists (caps = list size, one comment per entry); exact multiset match on the longest path, sub-multiset on the baseline-found path; keep `s shouldBe l` and the `> 0` pool checks verbatim; verify `OutputHistoryQueryCountSpec` passes
- [x] 2.3 Mutation: add a temporary unnamed read to the public history route; verify the spec fails naming that statement; save the run as evidence; revert
- [x] 2.4 Mutation: drop one expected entry; verify the spec fails naming it as missing; save as evidence; revert
- [x] 2.5 Inventory every other hand-set statement/query cap in backend tests (file:line, what it counts) into `.concertino/runs/HEL-2003/evidence/`; convert none
- [x] 2.6 Run the touched spec files in full plus the two other `CountingDataSource` specs; verify all green
