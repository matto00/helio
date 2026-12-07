## Standing Constraints

## 1. Red tests

### Tests

- [x] 1.1 Write `AssistantTlsConsentSpec` (D7 phrase table) and `AssistantTlsInsecureConsentSpec` (D7 converse cases), run both full files, confirm they fail for the right reason, save the red output as a .txt under the change dir's evidence folder and commit it before any implementation

## 2. Implementation

### Backend

- [x] 2.1 Factor the user's-own-text selection out of `UserTypedHosts` into a shared helper both use; `UserTypedHostsSpec` stays green
- [x] 2.2 Add `AssistantTlsConsent` (`given`, `check`, refusal and ask-the-user texts, D1-D3, D5); `AssistantTlsConsentSpec` green
- [x] 2.3 Compute consent in `AssistantService.converse` and pass it to `AssistantToolExecutor` (default false); compile
- [x] 2.4 Gate `test_connection` sql before the host gate and augment a TLS refusal result (D4.1, D5); converse spec cases green
- [x] 2.5 Gate `propose_pipeline`/`propose_combined` inline sql roots (D4.2); converse spec cases green
- [x] 2.6 Gate `propose_patch_set` inline sql roots in `AssistantPatchSetGate` (D4.3) and pin the name-only dataSource update (D4.4); green
- [x] 2.7 Add `tlsMode` to the test_connection and inline-root sql schema descriptions and the system prompt (D6); regenerate the golden file from HEAD with `HELIO_GOLDEN_WRITE` then prettier (diff = tlsMode text only); `AssistantProposalToolSchemasGoldenSpec` and `AssistantSystemPromptSpec` green

## 3. Verification

### Tests

- [x] 3.1 Mutation runs: remove each `check` call site, force consent true, drop the `assistantInstruction` append; each shows a named test red; record as .txt evidence
- [x] 3.2 Run every spec under `backend/src/test/scala/com/helio/services/assistant/` plus `AssistantProposalToolSchemasGoldenSpec`; all green
- [x] 3.3 Confirm no touched or created file passes ~400 lines (`wc -l`); split in this PR if one does
