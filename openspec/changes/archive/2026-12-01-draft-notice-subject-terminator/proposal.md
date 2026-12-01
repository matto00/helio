## Why

The draft-save refusal notice (`PipelineDraftNotices.tsx`, `error` case) has two wording defects. It appends
"Your draft is still here." straight after the server message, which usually has no terminator, so two sentences run
together. And since HEL-1542 (steps) and HEL-1895 (Outputs) its prefix names the subject while the server message
opens by naming the same subject again: `Couldn't save Output "X": Output "X": reads.outputs …`.

## What Changes

- The notice ends the server message with exactly one sentence terminator before "Your draft is still here.",
  adding "." only when the message does not already end in one.
- When the (labelled) message opens with its own subject, that subject is named once: the colon form
  (`Step "X": …`, `Output "X": …`) loses its leading `<Kind> "X": ` and keeps the `Couldn't save <kind> "X": ` prefix;
  the sentence form (`Step "X" has a lane reference …`) keeps the message whole and takes the existing bare
  `Couldn't save: ` prefix, so no sentence is left without its subject.
- No new user-facing wording; client-only. The server messages, schemas/ and API are unchanged.

## Capabilities

### New Capabilities

### Modified Capabilities
- `pipeline-draft-mode-ui`: "A refused save names steps by label" now requires the subject to be named once and the
  message to end in exactly one terminator before "Your draft is still here."

## Impact

- `frontend/src/features/pipelines/ui/PipelineDraftNotices.tsx` (and a small pure text helper beside it).
- `PipelineDraftNotices.test.tsx` (existing HEL-1542/1895 cases pin the duplicated strings; they change),
  `PipelineDetailPage.draftMode.test.tsx` (asserts the step prefix) checked for consequences.

## Non-goals

- Changing any server message (`DraftDiff.scala`, `DraftSaveTransaction.scala`) or the `DraftNotice` data shape.
- The `undoBlocked` notice and every other notice kind.
- Rewording the server's message text beyond removing the leading duplicated subject.
