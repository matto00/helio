## Why

`POST /api/refinements` validates the model's patch set through `PatchSetPreviewService.preview`, which dry-runs every
inline `rest_api`/`sql` root of a `pipeline` create: a live request to a model-chosen URL or SQL host. HEL-1862 closed
this for the assistant and HEL-2011 added the `tlsMode` consent rule there; refinement has neither, so a hostile name or
description in its grounding can steer an outbound request or an unverified TLS connection.

## What Changes

- Before preview, a refinement patch set's inline `rest_api`/`sql` pipeline-create roots get HEL-1862's host rule: the
  host must be a host of the user's own saved connectors/sources, or one the user typed in their own refinement
  messages. Anything else is refused with no request made.
- An inline `sql` root whose `tlsMode` is not `verify` is refused unless the user asked for it in their own refinement
  messages (HEL-2011's rule and helper).
- A refusal feeds the existing one-shot repair round; a second refusal is the existing `422 InvalidProposal`.
- The helpers (`HostKey`, `UserTypedHosts`, `SavedHostLookup`, `AssistantTlsConsent`) are reused, not copied; only
  visibility or a text-sequence entry point changes.
- No verify (`test_connection`-like) step is added to refinement (design D2).

## Capabilities

### New Capabilities

### Modified Capabilities
- `conversational-refinement`: adds the outbound host rule and the `tlsMode` consent rule for inline roots.

## Impact

- Backend only: `services/patchsets/RefinementService.scala`, a new gate beside it, small visibility/entry-point
  changes in `services/assistant/`, wiring in `api/ApiRoutesServiceWiring.scala`, new deterministic specs.
- No schema, migration, route or frontend change. Legitimate flows (typed or saved hosts, `verify` TLS) are unchanged.

## Non-goals

- Tightening the HEL-2011 consent wording (a separate ticket).
- Adding a connection-test step to refinement.
- Gating `sourceId` roots (saved sources are the user's own) or other entry points (MCP, `/api/pipelines`).
