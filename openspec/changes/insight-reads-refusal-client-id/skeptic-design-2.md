## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed tree: HEAD `ac03389b59d5b7e19b02416202b9cbdd35f46955`. The change dir holds untracked planning artifacts only.

### What I verified (with evidence)

- **Spawn guard:** `assert-cwd.sh` printed `READY ambient=/home/matt/Development/helio branch=bug/draft-save-insight-reads-client-id/HEL-1895`.
- **Root cause still matches the tree.** In `DraftDiff.scala`, a created Output resolves to `(cid, newId(), true)`.
  `readsOk` formats `s"Output '$id': $m"` using the minted `id`. The kind and move refusals use `key`, and both
  `readsOk` call sites have `key` in scope. The file is 443 lines (`wc -l`), so D1's change (message only, zero net
  lines) is feasible. `InsightReadsCheck` gets the id only for the self-reference test (`:29`).
- **Round-1 CR1 (spec contradiction) is resolved.** `specs/pipeline-draft-mode-ui/spec.md` is now a
  `## MODIFIED Requirements` block. Its header, "A refused save names steps by label", matches the living requirement
  exactly (`openspec/specs/pipeline-draft-mode-ui/spec.md:343`). All three living scenarios (lane cycle, created step,
  lane target removed) are kept word for word. The prefix sentence now separates the step prefix from the Output
  prefix. Design D3 cites the HEL-1542 sentence it supersedes.
- **Round-1 CR2 (visual trigger path) is resolved.** Design D4 and task 3.2 now state the live path for both subjects
  (read saved X, delete X in the same draft). They give the expected notice text, require the reads to change for the
  existing subject (tolerance rule), and say that a mocked response is not acceptable evidence and a failed live path
  must be reported.
- **Round-1 non-blocking notes are folded in:**
  - Task 1.1(a) now asserts that the set of UUIDs in the message equals the request's own reads ids.
  - Task 2.1(g) adds a guard for the `outputs[$i]: nodeStepId` step-subject case.
  - The HEL-1894 period issue is excluded explicitly.
- **D2 and D3 fit the client code.** `knownNames` (`draftSaveRequest.ts:57-68`) maps only Outputs with
  `isDraftClientId`. `ctx.outputs` is already available in `draftSaveNoticeFor` (`:205`). The `stepName` readers are
  the ones task 2.2 tells the executor to grep: `usePipelineDraftSave.ts:131,155,246`, `draftSaveRequest.ts:29,225`,
  `PipelineDraftNotices.tsx:44-45` and `draftSaveRequest.test.ts:99`. The existing assertion
  `PipelineDetailPage.draftMode.test.tsx:641` (`Couldn't save step "Filter rows"`) has a step subject, so it stays valid.
- **Every AC is covered by a task:**
  - AC1 (backend names the created Output by client id and the existing one by id): 1.1 and 1.2.
  - AC2 (the notice shows the Output's name): 2.1, 2.2 and 3.2.
  - AC3 (red on main): 1.1(a) and 2.1(a)(b)(d), with recorded mutations.
  - Driver additions (mutation, full spec files, both themes, no growth in `DraftDiff.scala`, no HEL-1894 work) all
    have a task.
- **No placeholders, contradictions or scope drift.** No TODO or TBD. Proposal, design, tasks and deltas agree. No
  API shape or schema change, so no contract delta is needed beyond the two spec deltas.

### Verdict: CONFIRM

### Non-blocking notes

- `tasks.md` has an empty `## Standing Constraints` / `### Backend` header pair before section 1. This is cosmetic.
- 1.1(b) and the backend spec scenario use "existing insight reads another insight". It is reachable only through the
  API, which is fine for a route spec. The executor should seed two saved insight Outputs directly.
- The UI delta's scenario "Existing insight Output reads another insight" cannot be reached in the UI (see D4). It is
  covered by jest only, which design D4 already says.
