- `backend/src/main/scala/com/helio/services/assistant/AssistantTlsConsent.scala` — new: consent decision from the user's own text, the tlsMode check, refusal and ask-the-user texts
- `backend/src/main/scala/com/helio/services/assistant/UserOwnText.scala` — new: the shared "user's own messages" selection
- `backend/src/main/scala/com/helio/services/assistant/UserTypedHosts.scala` — uses the shared selection (behaviour unchanged)
- `backend/src/main/scala/com/helio/services/assistant/AssistantToolExecutor.scala` — tlsConsent parameter (default false); consent check on test_connection sql and inline sql roots; TLS-refusal result carries assistantInstruction
- `backend/src/main/scala/com/helio/services/assistant/AssistantPatchSetGate.scala` — consent check for inline sql roots of a pipeline create (renamed firstUnverifiedRoot to firstRefusedRoot)
- `backend/src/main/scala/com/helio/services/assistant/AssistantService.scala` — computes consent once per turn and passes it to the executor
- `backend/src/main/scala/com/helio/services/assistant/AssistantSystemPrompt.scala` — the tlsMode rule in the test_connection paragraph
- `backend/src/main/scala/com/helio/api/protocols/assistant/AssistantProposalPipelineSchemas.scala` — SqlTlsModeDoc shared text; inline-root sql description lists tlsMode
- `backend/src/main/scala/com/helio/api/protocols/assistant/AssistantProposalToolSchemas.scala` — test_connection sql description lists tlsMode
- `backend/src/test/resources/assistant/proposal-tool-schemas-golden.json` — regenerated from HEAD; tlsMode text only (3 places)
- `backend/src/test/scala/com/helio/api/protocols/assistant/AssistantProposalToolSchemasGoldenSpec.scala` — header line: an intended schema change regenerates the fixture from HEAD
- `backend/src/test/scala/com/helio/api/protocols/assistant/AssistantProposalToolSchemasSpec.scala` — tlsMode listed in the three tool schemas
- `backend/src/test/scala/com/helio/services/assistant/AssistantSystemPromptSpec.scala` — the consent rule is in the prompt
- `backend/src/test/scala/com/helio/services/assistant/AssistantTlsConsentSpec.scala` — new: phrase table and check
- `backend/src/test/scala/com/helio/services/assistant/AssistantTlsInsecureConsentSpec.scala` — new: converse end to end, scripted transport
- `openspec/changes/assistant-tls-insecure-consent/evidence/red-run.txt`, `evidence/mutations-and-green.txt` — red, mutation and green evidence

Note: the `propose_patch_set` input schema describes a pipeline create's patch free-form, so it does not list `tlsMode` (and the golden diff
has no propose_patch_set change); the code gate in AssistantPatchSetGate covers that path.
