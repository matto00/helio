## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed at HEAD 113ded9b3bdccaac959081c736b2f6f058dee43e. The change dir is still untracked.

### What I verified (with evidence)
- Spawn guard: `assert-cwd.sh` printed READY, branch bug/draft-notice-wording/HEL-1894. I read the lane constraints.
- I read ticket.md, proposal.md, design.md, tasks.md, specs/pipeline-draft-mode-ui/spec.md and skeptic-design-1.md.
- Ground truth, current composition: in `ui/PipelineDraftNotices.tsx:40-47` the prefix is the subject prefix or
  `Couldn't save: `, followed by `{notice.message} Your draft is still here.`. Both defects are real.
- `hooks/draftSaveRequest.ts`: `labelIdsIn` and `subjectNamedBy` share one `idMatcher(names)`, and the subject is the
  earliest hit. So a non-null subject's `"<name>"` is always in the labelled message, and in the colon form the leading
  `<Kind> "<name>"` is always the subject (same kind and name). That makes Decision 2's exact-phrase test
  `^<Kind> "<name>":\s+` well-defined.
- Server shapes, re-probed in `DraftDiff.scala` and `DraftSaveTransaction.scala`:
  - Colon form: Step 233-306, Output 387/393/395.
  - Sentence form: 317, and DraftSaveTransaction 239 (ends in ".").
  - Subject not first: `outputs[$i]: nodeStepId '<sid>' …` (label from line 360, used at 421/424/426), and
    Duplicate 208/377 (root duplicates at 168 name roots, not steps or Outputs).
  - All match the design's Context list.

Round-1 change requests:
1. **Resolved.** Decision 2 now sends every non-colon-form message with a non-null subject to the bare
   `Couldn't save: ` prefix plus the whole message, so the subject is named once, inside the message.
   - The requirement text, the Risks section and the "Output refusal whose message names a step" scenario (now a full
     expected string) all agree.
   - Task 1.1 lists the subject-not-first jest case.
2. **Resolved.** Context lists DraftDiff 208, 377 and 424-426.
3. **Resolved.** Task 1.2 plans the edit to `PipelineDetailPage.draftMode.test.tsx:641`. I confirmed that test's
   message `Step s1 has an invalid filter: …` is the sentence form, so it moves to the bare prefix. Task 1.3 records
   the red run.
- Round-1 non-blocking note (quoted `"Why?"` ending): adopted, as a spec scenario and a task 1.1 jest case.

Wording:
- The only strings used are existing ones: `Couldn't save step|Output "X": `, `Couldn't save: `,
  `Your draft is still here.`.
- Nothing is new, so no escalation is needed.

Terminator rule:
- `/[.!?…]["'”’)\]]*$/` after trimming trailing whitespace is correct on the probed shapes:
  - DraftSaveTransaction 239's "." is kept.
  - `…"Revenue"` gets a ".".
  - DraftDiff 426's `…(a new step is named by nodeStepClientId)` gets a "." after ")".

Spec delta:
- The MODIFIED requirement covers all six base scenarios. I compared them against
  `openspec/specs/pipeline-draft-mode-ui/spec.md`.
- It adds four scenarios: colon-form step, no terminator, existing terminator, and quoted terminator.
- Each AC traces to it:
  - AC1: the requirement text and the terminator scenarios.
  - AC2: task 1.1.
  - AC3: Decision 2, plus the step and Output cases in task 1.1.
  - AC4: task 3.2.

Collateral pins:
- `e2e/hel1905-deleted-output-preview.spec.ts:109` filters on `Couldn't save` only, so it is unaffected.
- `StepCardFocused.test.tsx` and `SpineStepRow.tsx` match unrelated "Couldn't save" text.
- The only other reader of `notice.subject` is `PipelineDraftNotices.tsx`.

### Verdict: CONFIRM

### Non-blocking notes
- The spec example in "Output refusal whose message names a step" drops the real server text's trailing parenthetical
  `(a new step is named by nodeStepClientId)`. It matches the `draftSaveRequest.test.ts` case (g) fixture and is
  labelled "for example", so it is fine. A jest case using the full server text would also exercise the ")" terminator
  path.
- Decision 3's empty-remainder fallback is specified. An entity with an empty name is a similar degenerate edge and
  needs no action.
