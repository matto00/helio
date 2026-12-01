## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed at HEAD 113ded9b3bdccaac959081c736b2f6f058dee43e. The change dir is untracked, so nothing is committed yet.

### What I verified (with evidence)
- Spawn guard: `assert-cwd.sh` printed READY, branch bug/draft-notice-wording/HEL-1894.
- I read the lane constraints, ticket.md, proposal.md, design.md, tasks.md and specs/pipeline-draft-mode-ui/spec.md.
- Current composition, `PipelineDraftNotices.tsx` `error` case: subject prefix or `Couldn't save: `, then
  `{notice.message} Your draft is still here.`. This confirms both defects.
- Notice builder, `hooks/draftSaveRequest.ts:100-120`:
  - `labelIdsIn` swaps every known id for `"<name>"`.
  - `subjectNamedBy` picks the earliest known id, using the **same** `names` map.
  - So when `subject !== null`, the labelled message always contains `"<subject name>"` somewhere.
- Probe of server shapes, re-done myself:
  - `DraftDiff.scala` colon form: `Step '<key>': …` at 233-306 and `Output '<key>': …` at 387-395.
  - Sentence form: DraftDiff 317, DraftSaveTransaction 239 (ends in "."), DraftPreviewStepDecoder 29.
  - Messages whose first known id is **not** at the start:
    - `outputs[i]: nodeStepId '<sid>' is a step the draft removes / is not a step of the draft` (DraftDiff 424-426).
    - `Duplicate step id or clientId in the draft: a, b` (DraftDiff 208) and `Duplicate Output id …` (DraftDiff 377).
  - The design's probe does not list these, but they decide which branch of Decision 2 runs.
  - The cycle-guard `BadRequest(msg)` at DraftSaveTransaction 124 names no step id, so it doesn't matter here.
- Existing pins:
  - `hooks/draftSaveRequest.test.ts:361-364` case (g): message `outputs[0]: nodeStepId '<sortStep.id>' is not a step
    of the draft` gives subject step "Sort rows".
  - `ui/PipelineDraftNotices.test.tsx:45,76` pin the duplicated strings.
  - `ui/PipelineDetailPage.draftMode.test.tsx:631-645` uses message `Step s1 has an invalid filter: …` and asserts
    `/Couldn't save step "Filter rows"/`.
- Spec delta against `openspec/specs/pipeline-draft-mode-ui/spec.md`:
  - The MODIFIED header matches exactly.
  - All six existing scenarios are carried, plus three new ones.
- Wording (concern a): the colon and sentence rules use only existing strings (`Couldn't save step|Output "X": `,
  `Couldn't save: `, `Your draft is still here.`). No new words are introduced, so self-approval is within the copy
  rule.
- Terminator rule (concern c): `/[.!?…]["'”’)\]]*$/` after trimming trailing whitespace is sound for every probed
  shape. Examples:
  - `…"Revenue"` gets a period.
  - `…step(s)` gets a period.
  - DraftSaveTransaction 239's `.` is not doubled.

### Verdict: REFUTE

### Change Requests
1. **The "otherwise" branch of Decision 2 always names the subject twice, by construction. The spec delta contradicts
   itself on this.**
   - Why it can't name the subject once: `subject` comes from an id in the message, and `labelIdsIn` swaps that id
     for `"<name>"` from the same map. So "subject prefix + whole message" always repeats the name.
   - Concrete trace, the probed DraftDiff 426 shape and test (g):
     `Couldn't save step "Sort rows": outputs[0]: nodeStepId "Sort rows" is not a step of the draft. Your draft is
     still here.`
   - The same happens for `Duplicate step id or clientId in the draft: "A", "B"`.
   - The spec delta's own requirement text ("otherwise it SHALL read `Couldn't save step "<label>": ` … followed by the
     whole message") produces this. Yet its scenario "Output refusal whose message names a step" says the step "is
     named once". It also fails AC 3 ("names its subject once, not twice, for both step and Output refusals").
   - Fix, using only existing wording: any message that is not the leading colon form takes the bare
     `Couldn't save: ` prefix with the whole message. That covers both the sentence form and the mid-message subject.
     The subject is then named once, inside the message.
   - Update design Decision 2, the Risks section, the requirement text and the "Output refusal whose message names a
     step" scenario. Make that scenario's THEN state the full expected string.
   - Add a jest case for this shape in `PipelineDraftNotices.test.tsx`. Update task 1.1 to list it.
2. **The design's probe list (Context) must include the non-leading-subject shapes** (DraftDiff 208, 377, 424-426).
   The completeness of the "always subject-first" claim is load-bearing for Decision 2, and it is false for these.
3. **Add an explicit task to update `ui/PipelineDetailPage.draftMode.test.tsx:641`.**
   - Its message `Step s1 has an invalid filter: …` labels to the sentence form.
   - Under Decision 2 it will render `Couldn't save: Step "Filter rows" has …`, so `/Couldn't save step "Filter
     rows"/` must change.
   - Task 3.1 only "runs" it. The update needs to be a planned edit, with the red run recorded in 1.3, not discovered
     as a surprise failure.

### Non-blocking notes
- Terminator: a message whose last token is a quoted label ending in a terminator (an Output named `Why?`) gets no
  added period: `…"Why?" Your draft is still here.`. That is acceptable under the AC's "never doubles", but worth one
  jest case or a sentence in Decision 3 so it is a known choice.
- DraftPreviewStepDecoder 29 belongs to the preview path, not the save notice. Listing it is harmless.
