# HEL-2007: Refinement patch-set preview can fetch a model-chosen host through an inline source root

## Description

Found while delivering HEL-1862.

HEL-1862 gated the in-app assistant. Its outbound source requests now reach only hosts of the user's own saved
connectors and sources, or hosts the user typed. That covers `test_connection` and a `propose_patch_set` pipeline
create with an inline root.

Conversational refinement (`RefinementService`) was out of scope, and it has the same opening:

- `RefinementService.parseAndValidate` (`RefinementService.scala` ~l.121-134) runs the patch set the model writes
  through the same `PatchSetPreviewService.preview`.
- Its prompt (`RefinementEditShape.scala` ~l.268-276) offers a `pipeline` create with an inline `restConfig` or
  `sqlConfig` root.
- Preview dry-runs every root (`PatchSetPipelineResolvers.scala` ~l.143-163). An inline root sends a live
  `dryRunRestSchema` or `dryRunSqlSchema` request to the model's URL, headers or SQL host, with no host rule.

Refinement grounding has no sample rows, so the exposure is lower than the assistant's. A hostile name or description
on a source, dashboard or pipeline could still steer the model.

## Acceptance criteria

- [ ] A refinement patch set whose `pipeline` create has an inline `rest_api` or `sql` root gets the same host rule as
  HEL-1862: the host must belong to the user's own saved connectors or sources, or the user must have typed it. Any
  other host is refused before any request.
- [ ] Host matching reuses HEL-1862's `HostKey`, `UserTypedHosts` and `SavedHostLookup`. It does not copy them.
- [ ] A deterministic test (scripted model transport, no API key) shows that an injected host causes no request, and
  that removing the check turns the test red.

## Added scope (owner, 2026-12-07)

From HEL-2011's follow-up triage: the refinement chat (`POST /api/refinements`) has no `tlsMode` consent check. A
patch-set pipeline create there can carry an inline SQL root with `tlsMode: "insecure"`, and the preview runs it.

- [ ] Apply HEL-2011's consent rule to the refinement surface as well: insecure only when the user asked in their own
  words, enforced in code before any connection or preview. Reuse HEL-2011's helper rather than copying it.
- [ ] Write a deterministic test that fails first, covering both cases: the user did not ask, and the user asked.

## Agent notes

origin_kind: followup, origin_ticket: HEL-1862. Reuse `AssistantPatchSetGate`'s approach (checks pipeline-create roots
before preview) and `services/assistant/HostKey.scala`, `SavedHostLookup.scala`, `UserTypedHosts.scala`. Refinement has
no `test_connection` step: decide whether an approved inline root needs one, or whether a host check alone is enough.
Evidence: `.concertino/runs/HEL-1862/evidence/`.
