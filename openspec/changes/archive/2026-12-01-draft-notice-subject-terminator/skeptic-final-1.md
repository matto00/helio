## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed HEAD 930a9e30ea628ada90df07e224709e286e11be1d against the live-resolved base 113ded9b3bdccaac959081c736b2f6f058dee43e (`resolve-review-base.sh`, exit 0). One commit on the branch. Worktree is clean apart from the untracked evaluation-1.md.

### What I verified (with evidence)

- **Cwd guard:** `assert-cwd.sh` → `READY ambient=/home/matt/Development/helio branch=bug/draft-notice-wording/HEL-1894`.
- **Diff (ground truth):** the frontend change is `ui/saveRefusalText.ts` (new, 32 lines), `PipelineDraftNotices.tsx` (renders `saveRefusalText(notice)`), and two test files. No server, schema or CSS change.
- **Server message shapes (read myself):** `DraftDiff.scala:233-306,387-395` use the colon form `Step '<key>': …` / `Output '<key>': …`. `DraftDiff.scala:317` uses the sentence form `Step '<key>' has a lane reference …`. `DraftDiff.scala:424-426` (`outputs[i]: nodeStepId '…' …`) has the subject later in the message. `draftSaveRequest.ts` `labelIdsIn` consumes the single quotes and writes `"<label>"`, so the helper's `^Step "<name>":\s+` anchor matches the labelled colon form exactly. The name is regex-escaped. The message is trimmed before the match and `\s+` needs at least one character, so the remainder can never be empty.
- **AC1 (exactly one terminator, never doubled):** `TERMINATED = /[.!?…]["'”’)\]]*$/` (`saveRefusalText.ts:6`). A `.` is appended only when the message does not match (`:30`). A message ending in `)` with no terminator before it gets a `.`. A message ending in `.`, `?`, `!` or a quoted `?"` gets nothing added. In the live app, a sentence-form message that already ended in `.` rendered `…its descendant. Your draft is still here.` with a single period.
- **AC2 (jest cases):** `PipelineDraftNotices.test.tsx` has "adds a period to a message with no terminator", "does not double a period", `it.each(["bad?","bad!"])`, and the quoted-`Why?` case. All present.
- **AC3 (subject named once, step and Output, jest for both):** the step and Output colon-form cases, the sentence-form bare-prefix case, the subject-not-first case, and the updated HEL-1542/1895 pins all exist. The pins go through real ids, so the id-to-label path is exercised.
- **Gates, fresh (my run):** after `nice -n 19 npm ci` (exit 0), targeted jest (`PipelineDraftNotices|PipelineDetailPage.draftMode|draftSaveRequest|usePipelineDraftSave`, 3 workers, nice 19) passed 7 suites and 77 tests. `npm run typecheck` reported no errors. eslint with `--max-warnings 0` on the three changed UI files exited 0. I relied on the evaluator's pasted full-suite, format and build results. They are specific, with exit codes and counts, and the change is a small pure client helper.
- **Red-first (known deviation):** the committed `red-run.txt` reads `Tests: 11 failed, 27 passed, 38 total` against the unchanged code. It was committed together with the implementation because the pre-commit hook runs the full jest suite and refuses a red commit. Lane constraint C12 explicitly allows this fallback: keep the red run as .txt evidence and say so. The red run is genuine and covers the new cases, so I accept it. Not blocking.
- **Wording rule:** the only strings are the existing `Couldn't save: `, `Couldn't save step|Output "X": ` and ` Your draft is still here.`, so there is no new copy. Sentence-form and subject-not-first refusals now use the existing bare prefix. That is the deliberate change the design gate confirmed in round 2, and it is reflected in the spec delta.
- **AC4: visual check on the running app, both themes (my own run).** I started the servers on lane ports 7326/10233 with the lane DB via `start-servers.sh` and got `assert-phase servers` PASS. The Playwright page was on port 7326 with no dialog open for each reading. Screenshots (persisted):
  - Output refusal, a **real server 400** (the insight reads an Output the draft deletes). Text: `Couldn't save Output "Weekly summary": reads.outputs must name other non-insight Outputs of this pipeline (not another insight, or an unknown Output): "Revenue". Your draft is still here.`
    - light: /home/matt/Development/helio/.concertino/runs/HEL-1894/evidence/.concertino/scratch/HEL-1894/skeptic-output-light.png
    - dark: /home/matt/Development/helio/.concertino/runs/HEL-1894/evidence/.concertino/scratch/HEL-1894/skeptic-output-dark.png
  - Step refusal, colon form. The server message was stubbed at the XHR layer with the real `DraftDiff.scala:298` shape and the real step id; the id-to-label mapping and the rendering are real client code. Text: `Couldn't save step "Filter rows": operator '??' is not supported. Your draft is still here.`
    - dark: /home/matt/Development/helio/.concertino/runs/HEL-1894/evidence/.concertino/scratch/HEL-1894/skeptic-step-dark.png
  - Step refusal, sentence form (bare prefix). The evaluator noted this case had no screenshot. Text: `Couldn't save: Step "Filter rows" has a lane reference to "Filter rows", which would be its descendant. Your draft is still here.`
    - light: /home/matt/Development/helio/.concertino/runs/HEL-1894/evidence/.concertino/scratch/HEL-1894/skeptic-step-sentence-light.png
  - The executor's step-light and output-dark screenshots in the evidence dir complete the matrix and match what I saw.
  - Design judgment: the change is text-only inside the unchanged `draft-notice--error` container, which uses token-driven tint. Both themes keep contrast parity (dark computed background `color(srgb .945 .482 .404 / .14)`). Two-line wrap and Dismiss alignment are fine at 1280. Consistent with the sibling draft badge. Nothing off-pattern.
  - Console: the only errors were a pre-existing 404 on `/schedule` (no schedule set) and a 403 on `/api/assistant-models` (free tier). Neither is related to this change.
- Every claim above rests on content (the rendered text plus screenshots). No claim depends on mtime ordering.
- **Cleanup:** discarded the draft, deleted my throwaway user by exact id with `buildUserDeleteSql` (the count afterwards is 0), and stopped the servers with `stop-servers.sh` (`STOPPED ports=7326,10233`).

### Verdict: CONFIRM

### Non-blocking notes
- The committed `red-run.txt` is a full 2015-line jest dump. A failing-test summary would have been enough in the change dir, since the full run is already in the durable evidence dir.
- `saveRefusalText.ts:4` redeclares `RefusalSubject` instead of importing `DraftNoticeSubject` (the same point the evaluator made).
- A subject name containing a literal `"` would make the label-wrapped message ambiguous to a reader. The match is still exact, so this is cosmetic only and pre-existing.
