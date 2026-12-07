## New production files
- `backend/src/main/scala/com/helio/services/assistant/HostKey.scala` — canonical host key (design D6), SQL host rule, REST url keying with the outbound request's own `Uri` parser
- `backend/src/main/scala/com/helio/services/assistant/UserTypedHosts.scala` — hosts typed in user-role Text blocks and the new message only (D5)
- `backend/src/main/scala/com/helio/services/assistant/AssistantConnectionGate.scala` — admit/refuse decision, `ApprovedHosts`, per-turn memoised `TurnApprovedHosts` (D1-D3)
- `backend/src/main/scala/com/helio/services/assistant/SavedHostLookup.scala` — `SavedHosts`, `SavedHostLookup`, `RepositorySavedHostLookup` (D4)
- `backend/src/main/scala/com/helio/infrastructure/persistence/sources/DataSourceHostProjection.scala` — NEW unpaged owner-scoped projection of rest_api/sql configs (no existing repository file edited)

## Modified production files
- `backend/src/main/scala/com/helio/services/assistant/AssistantToolExecutor.scala` — two defaulted constructor params; gate runs before `testRest`/`testSql` (365 lines)
- `backend/src/main/scala/com/helio/services/assistant/AssistantService.scala` — defaulted `savedHostLookup` param; typed hosts computed before the loop
- `backend/src/main/scala/com/helio/services/assistant/AssistantStopMessages.scala` — refusal-only fixed sentence; a refusal is never the quoted last error (D9)
- `backend/src/main/scala/com/helio/services/assistant/AssistantSystemPrompt.scala` — untrusted-content section and test_connection host rule (D7)
- `backend/src/main/scala/com/helio/api/protocols/assistant/AssistantProposalToolSchemas.scala` — one sentence on the test_connection description (D7)
- `backend/src/main/scala/com/helio/api/ApiRoutesServiceWiring.scala` — builds and passes the lookup (320 lines)

## New tests
- `HostKeySpec`, `UserTypedHostsSpec`, `AssistantConnectionGateSpec`, `SavedHostLookupSpec` (embedded Postgres, more than one `Page.MaxLimit` page of sql sources), `AssistantTestConnectionInjectionSpec` (D8), `AssistantStopMessagesRefusalSpec` (D9), all under `backend/src/test/scala/com/helio/services/assistant/`
- `backend/src/test/scala/com/helio/domain/connectors/RestRequestComposerJoinUrlAuthoritySpec.scala` — pins that `joinUrl` keeps the base authority

## Existing-spec changes (task 2.7; no assertion weakened)
- `AssistantSystemPromptSpec` — two added cases (D7)
- `AssistantToolExecutorSupport` — `newExecutor` gains `typedHosts` (default `ExampleHosts`: api.example.com:443 and db.example.com:5432, the hosts `restConfig()`/`sqlConfig()` target), `savedHosts`, `savedLookup`
- `AssistantToolExecutorSpec` — the DNS-failure dispatch case approves `lm-api-reads.espn.com:443` through `typedHosts`
- `AssistantToolExecutorRemoteErrorCapSpec` — constructs the executor with typed host `localhost:<stub port>`
- `ProposalRestPaginationCarryoverSpec` — the executor gets typed host `localhost:<stub port>`
- `AssistantServiceFailureBudgetSpec` — the scripted user message now contains `https://api.example.com/data`
- `src/test/resources/assistant/proposal-tool-schemas-golden.json` — regenerated deliberately: ONE line changes, the test_connection description gains "Only reaches hosts of the user's saved sources or connectors, or hosts the user typed in this conversation; if a host is refused, do not retry, ask the user to paste or confirm the URL."
- Specs that turned red and were fixed: AssistantServiceFailureBudgetSpec, AssistantToolExecutorSpec, AssistantToolExecutorGateSpec (via support default), AssistantToolExecutorRemoteErrorCapSpec, ProposalRestPaginationCarryoverSpec, CredentialSurfaceEnumerationSpec (a comment in the new gate file contained the banned token; reworded, spec untouched). AssistantServicePromptHistorySpec and AssistantTelemetrySpec needed no change (they script no test_connection call).

## Cycle 3 (skeptic-final-1.md)
- `backend/src/main/scala/com/helio/services/assistant/AssistantPatchSetGate.scala` — new: refuses a `pipeline` create edit with an unverified inline rest/sql root before the patch-set preview (the only patch-set edit that fetches)
- `backend/src/main/scala/com/helio/services/assistant/AssistantToolExecutor.scala` — `executeProposePatchSet` runs the gate before `preview`; preview moved to `previewPatchSet`
- `backend/src/test/scala/com/helio/services/assistant/AssistantPatchSetInjectionSpec.scala` — new: real `PatchSetPreviewService`, rest/sql injection and control cases
- `design.md` (D10 and Context correction), `specs/.../spec.md` (new requirement), `tasks.md` (section 4)

## Declared test paths (full paths for the squash declaration check)
- `backend/src/test/resources/assistant/proposal-tool-schemas-golden.json`
- `backend/src/test/scala/com/helio/services/assistant/AssistantConnectionGateSpec.scala`
- `backend/src/test/scala/com/helio/services/assistant/AssistantServiceFailureBudgetSpec.scala`
- `backend/src/test/scala/com/helio/services/assistant/AssistantStopMessagesRefusalSpec.scala`
- `backend/src/test/scala/com/helio/services/assistant/AssistantSystemPromptSpec.scala`
- `backend/src/test/scala/com/helio/services/assistant/AssistantTestConnectionInjectionSpec.scala`
- `backend/src/test/scala/com/helio/services/assistant/AssistantToolExecutorRemoteErrorCapSpec.scala`
- `backend/src/test/scala/com/helio/services/assistant/AssistantToolExecutorSpec.scala`
- `backend/src/test/scala/com/helio/services/assistant/AssistantToolExecutorSupport.scala`
- `backend/src/test/scala/com/helio/services/assistant/HostKeySpec.scala`
- `backend/src/test/scala/com/helio/services/assistant/SavedHostLookupSpec.scala`
- `backend/src/test/scala/com/helio/services/assistant/UserTypedHostsSpec.scala`
- `backend/src/test/scala/com/helio/services/pipelines/ProposalRestPaginationCarryoverSpec.scala`

## Evidence
- `red-run.txt` (committed before any implementation code), mutation results in `.concertino/runs/HEL-1862/evidence/mutation-results.txt`
