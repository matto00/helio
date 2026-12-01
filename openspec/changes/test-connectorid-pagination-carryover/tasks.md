## Standing Constraints

- [C1] Guard tests: each new test is labelled a guard test and proven red against a recorded, committed (.txt) mutation run that drops `pagination` on its path, then green with the mutation reverted; no production code in the final diff.

### Backend

## 1. Backend connectorId leg

- [x] 1.1 Add a connectorId-root paged leg to ProposalRestPaginationCarryoverSpec (Connector on the stub, endpoint /pages, reuse assertPagedEndToEnd); verify the full spec file passes
- [x] 1.2 Mutation-run: drop pagination on the connectorId mapping path, run the full spec file, record red as .txt, revert, re-run green

### Frontend

## 2. Frontend resolution test

- [x] 2.1 Add a resolvePipelineConnectorRef test that a newConnector root's config.pagination survives; verify unresolvedConnectorRefs.test.ts passes
- [x] 2.2 Mutation-run: strip pagination in resolvePipelineConnectorRef, run the full test file, record red as .txt, revert, re-run green

### Tests

## 3. Verification

- [x] 3.1 Confirm `git diff --stat` against the review base touches only the two test files, evidence .txt files and the change dir
