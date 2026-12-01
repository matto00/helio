## Standing Constraints

- [C1] Pure structural refactor: moved code is verbatim; no bug fixes, renames of public methods, signature changes,
  error-string, log-line or log-category changes. A noticed bug is raised as a follow-up, never fixed here.
- [C2] No existing spec file is edited (RestPaginatedRunSpec especially: HEL-1902 owns it); the same spec list runs
  unedited before and after.
- [C3] Red proof is a mutation inside moved code, caught by the unedited specs, recorded as .txt, never committed.

### Backend

## 1. Baseline

- [x] 1.1 Run the spec list unedited on the base commit; record per-file results in evidence/before.txt. List:
  domain/connectors RestApiConnectorDriver{,Body,ConnectorResolution,ErrorCap,KindGuard,Pagination,PendingGuard,
  QueryParams,Templating}Spec, RestPagedFetchDeadlineSpec, RestPaginationFormSeamSpec, RestPaginationSpec,
  ConnectorAuthShapeSpec, RemoteErrorBodyPrefixSpec, RemoteErrorTextSpec; services/pipelines RestPaginatedRunSpec,
  ProposalRestPaginationCarryoverSpec, ProposalDryRunEgressGuardSpec, ProposalDryRunRestSchemaSpec; services/sources
  RestConnectorEgressGuardSpec, PinnedPoolReuseSpec, SourceServiceBareUrlParametersSpec,
  SourceServiceBareUrlQueryParamsSpec, RestSourceConnectorMigrationSpec; services/proposals ProposalDryRunParitySpec;
  api/routes/pipelines PipelineApplyProposalRemoteErrorCapSpec; services/assistant
  AssistantToolExecutorRemoteErrorCapSpec; api/routes/sources DataSourceRoutesSpec (28 files). Verify: every file green, PER-SUITE test counts recorded, none 0.

## 2. Move

- [x] 2.1 Create RestRequestComposer (design D1) and point the driver at it; keep joinUrl delegate (D2). Verify: compiles.
- [x] 2.2 Create RestRequestIssuer (D3, D4) and point the driver at it. Verify: compiles; grep shows the logger category.
- [x] 2.3 Measure `wc -l`; if driver > 400 apply D5. Verify: driver <= 400 and every touched/new file <= 400.

### Tests

## 3. Evidence

- [x] 3.1 Mutation in moved RestRequestComposer code; unedited specs fail; evidence/red-composer.txt; revert.
- [x] 3.2 Mutation in moved RestRequestIssuer code; unedited specs fail; evidence/red-issuer.txt; revert.
- [x] 3.3 Run the 1.1 list on the final head; evidence/after.txt with the same 28 files and per-suite counts as before.txt.
- [x] 3.4 `git diff <base> -- backend/src/test` is empty; scala quality check and pre-commit hook pass.
