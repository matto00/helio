## Why

`POST /api/pipelines/:id/draft/save` refuses an insight Output whose `config.reads.outputs` names an unknown Output or
another insight. The 400 reads `Output '<id>': reads.outputs must name ...`, and for an Output the draft creates `<id>`
is the id the server minted during the save (`DraftDiff.planOutputs`, `readsOk`), not the `clientId` the request sent.
The client holds no such id, so the notice shows a meaningless id (HEL-1733 D9 says a 400 names a created Output by its
client id). On the client, the notice maps only CREATED Output client ids to names, so an EXISTING Output named in the
message also shows as a raw id, and an Output subject is introduced as "Couldn't save step".

## What Changes

- Backend: the insight-reads refusal in `DraftDiff.planOutputs` names its subject Output by the draft key (the
  `clientId` for a created Output, the stored id for an existing one), as the kind/move refusals beside it already do.
  No new lines in `DraftDiff.scala`.
- Frontend: `draftSaveRequest.ts` maps every Output id the page knows (draft Outputs, created and existing, then saved
  Outputs) to its name in the refusal notice, after steps. The notice's prefix names an Output subject as
  `Couldn't save Output "<name>": ` rather than `Couldn't save step "<name>": `.

## Capabilities

### New Capabilities

### Modified Capabilities
- `pipeline-draft-save`: an insight-reads refusal names Outputs by the keys the client sent.
- `pipeline-draft-mode-ui`: a refused save shows Outputs by name, and an Output subject is called an Output.

## Impact

- `backend/src/main/scala/com/helio/services/pipelines/draft/DraftDiff.scala` (message only, no line growth).
- `frontend/src/features/pipelines/hooks/draftSaveRequest.ts`, `ui/PipelineDraftNotices.tsx` (prefix wording).
- Tests: a new DB-backed draft-save route spec for the insight-reads refusal; jest in `draftSaveRequest.test.ts` and
  `PipelineDraftNotices.test.tsx`. No migration, no API shape change.
