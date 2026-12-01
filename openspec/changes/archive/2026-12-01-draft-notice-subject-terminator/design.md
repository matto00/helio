## Context

`PipelineDraftNotices.tsx` renders `notice.kind === "error"` as a prefix plus `{notice.message} Your draft is still
here.` The prefix is `Couldn't save step|Output "<name>": ` when `notice.subject` is set, else `Couldn't save: `.
`noticeForSaveError` (`hooks/draftSaveRequest.ts`) builds the notice: `message` is the server text with every known
id replaced by its label in double quotes (`labelIdsIn`); `subject` is the entity whose id occurs earliest
(`subjectNamedBy`). Server messages that name a step or Output (probe of `DraftDiff.scala`, `DraftSaveTransaction.scala`) come in
three shapes:

- colon form, subject first: `Step '<key>': <rest>` (DraftDiff 233-306) and `Output '<key>': <rest>` (DraftDiff
  387-395);
- sentence form, subject first: `Step '<key>' has a lane reference to '<target>', which …` (DraftDiff 317,
  DraftSaveTransaction 239); `Step '<id>' has an unknown kind …` (DraftPreviewStepDecoder 29) is the preview path,
  not this notice;
- subject not first: `outputs[i]: nodeStepId '<sid>' is a step the draft removes` / `… is not a step of the draft`
  (DraftDiff 424-426; `hooks/draftSaveRequest.test.ts` case (g) gives it subject step "Sort rows"), and
  `Duplicate step id or clientId in the draft: a, b` (DraftDiff 208) / `Duplicate Output id …` (DraftDiff 377).

Because `subjectNamedBy` and `labelIdsIn` use the same id map, a non-null subject's `"<name>"` ALWAYS appears in the
labelled message. So today's "subject prefix + whole message" names the subject twice in every shape, not only the
subject-first ones.

None end in a terminator except DraftSaveTransaction 239 (ends "."). So the duplicate is a client composition defect
(the server message is self-contained by design); the fix is client-side, per the driver's constraint.

## Goals / Non-Goals

**Goals:** exactly one terminator before "Your draft is still here."; subject named once for step and Output refusals;
no new wording. **Non-Goals:** server message changes, `DraftNotice` shape changes, other notice kinds.

## Decisions

1. **A pure helper composes the text.** Add `saveRefusalText(notice)` (exported, in a new
   `ui/saveRefusalText.ts` or inside `PipelineDraftNotices.tsx`; executor's call) taking the `error` notice's
   `message` and `subject` and returning the full sentence string. The component renders its result. Keeps
   `DraftNotice` unchanged so `noticeForSaveError`, kept-draft storage and every other consumer are untouched.
2. **Subject dedupe: one rule, two outcomes.** With `subject = {kind, name}`, kind word `Step` (step) or `Output`
   (output), and `name` regex-escaped, test the message against `^<Kind> "<name>":\s+` (colon form).
   - Colon form matches: drop that leading phrase, colon and whitespace; render `Couldn't save <kind> "<name>": `
     + the rest. The subject is named once, in the prefix.
   - Anything else with a non-null subject (sentence form, subject-not-first, duplicate-id lists): render the bare
     existing `Couldn't save: ` + the whole message. The subject is named once, inside the message (it is always
     there, see Context).
   - `subject === null`: unchanged, `Couldn't save: ` + message.
   Alternative rejected: always strip a leading `<Kind> "<name>" ` — the sentence form would read
   `Couldn't save step "Sort rows": has a lane reference …`, a subjectless fragment. Alternative rejected: always use
   `Couldn't save: ` — leaves `Couldn't save: Output "X": reads…` with two colons and drops the HEL-1542/1895 prefix
   for the common colon form. Alternative rejected: a pronoun (`it has …`) — new wording, a product call.
3. **Terminator.** After dedupe, trim trailing whitespace; if the message matches `/[.!?…]["'”’)\]]*$/` it already
   ends a sentence and is kept as is; otherwise append `.`. Then a single space and `Your draft is still here.`
   If dropping the colon-form phrase would leave an empty message (not produced by any server message today), do
   not dedupe: keep the whole message with the subject prefix.
4. **Spec delta** modifies "A refused save names steps by label": the lane-cycle scenario now reads
   `Couldn't save: Step "Sort rows" has a lane reference to "Limit", which would be its descendant. Your draft is
   still here.`; the "Output refusal whose message names a step" scenario reads `Couldn't save: outputs[0]: nodeStepId
   "Sort rows" is not a step of the draft. Your draft is still here.`; the Output scenarios read `Couldn't save Output "Weekly summary": reads.outputs …"Revenue". Your
   draft is still here.`; add terminator scenarios.

## Risks / Trade-offs

- Every non-colon-form refusal (sentence form, subject-not-first, duplicate lists) loses its `Couldn't save <kind>
  "X"` prefix (HEL-1542/1895) in favour of the existing bare prefix; the subject is still named, once, in the message.
  This is a deliberate spec change to existing scenarios (Decision 2).
- Matching on labelled text: a label containing `"` is still matched exactly because the name is regex-escaped and
  `labelIdsIn` wraps it in `"…"` verbatim.
- Existing jest pins of the duplicated strings (`PipelineDraftNotices.test.tsx:45,76`) change.
  `PipelineDetailPage.draftMode.test.tsx:631-645` sends `Step s1 has an invalid filter: …` (sentence form) and asserts
  `/Couldn't save step "Filter rows"/`; it MUST be updated to the bare-prefix text (a planned edit, task 1.2).
- e2e `hel1905-deleted-output-preview.spec.ts:109` filters on `Couldn't save` only: unaffected.

## Planner Notes

- Self-approved: client-only fix (probe shows server messages are subject-first by design and correct on their own).
- Self-approved: Decision 2's split rule — uses only existing wording ("Couldn't save: ", "Couldn't save step|Output").
- Visual check: run the real app on the lane ports, provoke one step (sentence or colon form) and one Output refusal,
  screenshot both in light and dark into `.concertino/runs/HEL-1894/evidence/`. The HEL-1895 throwaway spec
  (`.concertino/runs/HEL-1895/evidence/zz-hel1895-visual.spec.ts.txt`) shows how to provoke an Output refusal.
