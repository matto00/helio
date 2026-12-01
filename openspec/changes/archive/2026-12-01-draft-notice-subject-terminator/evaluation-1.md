## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed: HEAD 930a9e30ea628ada90df07e224709e286e11be1d against the live-resolved base 113ded9b3bdccaac959081c736b2f6f058dee43e (`resolve-review-base.sh`).

### Phase 1: Spec Review — PASS
Issues: none.

- AC1 (exactly one terminator, never doubled): `saveRefusalText.ts:6,30` (`TERMINATED = /[.!?…]["'”’)\]]*$/`; `.` appended only when the message does not match). Checked against the real server shapes: DraftSaveTransaction.scala:239 ends in `.` (not doubled; the HEL-1542 jest case uses that exact shape and mutation M1 turns it red), DraftDiff colon forms end with no terminator (a `.` is added), and the DraftDiff 424-426 form ends in `)` with no terminator before it (a `.` is added; covered by a jest case).
- AC2 (jest: no period / period / other terminator): `PipelineDraftNotices.test.tsx` "adds a period…", "does not double a period", `it.each(["bad?", "bad!"])`, and a quoted `"Why?"` ending.
- AC3 (subject named once, step and Output, jest for both): colon-form step and Output cases, the sentence-form case, the subject-not-first case, and the updated HEL-1542/HEL-1895 pins (those go through real ids, so the id-to-label mapping is still covered).
- AC4 (visual check of both notice kinds, running app, both themes): see Phase 3.
- No new user-facing wording: only the existing "Couldn't save: ", "Couldn't save step|Output \"X\": " and "Your draft is still here." are used (lane copy rule honoured). Client-only, as the driver constraint requires. Server, schemas and API are unchanged.
- Tasks 1.1-3.2 are all marked done and match the diff. The spec delta (`specs/pipeline-draft-mode-ui/spec.md`) describes the implemented behaviour, including the deliberate move from the subject prefix to the bare prefix for the sentence and subject-not-first forms. The skeptic confirmed that move in design round 2.
- `workflow-state.md` CONSTRAINTS: `[]`; nothing to honour beyond the lane constraints, which are honoured.
- Red first: `red-run.txt` (committed, byte-identical to `.concertino/runs/HEL-1894/evidence/red-run.txt`) shows 11 failed / 38 tests against unchanged code, covering every new case plus the draftMode case. It was committed together with the implementation because the pre-commit hook runs the full jest suite. Lane constraint C12 explicitly allows that fallback.
- Mutations (`evidence/mutations.txt`): M1 (always append), M2 (never append), M3 (no colon dedupe) and M4 (always strip the leading subject, including the sentence form) each turn between 3 and 9 tests red. Every rule is guarded.

### Phase 2: Code Review — PASS
Gates, run fresh by the evaluator in WORKTREE_PATH after `cd frontend && nice -n 19 npm ci`:
- `npm run lint`: exit 0
- `npm run format:check`: exit 0
- `npm run typecheck`: exit 0
- `npm test` (HELIO_JEST_MAX_WORKERS=3, nice 19, lane DB): exit 0. Root: 89 suites / 941 tests. Frontend: 957 suites / 11204 tests, all passing.
- `npm --prefix frontend run build`: exit 0
- `git status` is clean after the gates.

Code: the pure helper is small (32 lines) and does not change the `DraftNotice` shape, `noticeForSaveError` or any other consumer. The subject name is regex-escaped (`escapeRegExp`), so a label containing regex metacharacters or `"` matches exactly. The anchored `^<Kind> "<name>":\s+` match leaves the sentence form (`Step "X" has …`) untouched by construction. The result renders as a text child, so there is no XSS surface. The file-header comment follows the CONTRIBUTING comment standard (ticket-prefixed, explains why). No dead code or TODOs. `DESIGN.md` [mechanical]: no CSS or class change; the `draft-notice__text` container is unchanged.

Issues: none blocking (see suggestions).

### Phase 3: UI Review — PASS
Trigger: `frontend/**`. Evidence used: the executor's screenshots in the durable run dir (not regenerated). I judged them sufficient because:
- The change is text-only inside an unchanged DOM/CSS container. Each screenshot is self-authenticating: it shows the new wording, which only the new code can produce. No claim here rests on mtime ordering.
- Output refusal: a real server 400 provoked on the running app (lane ports, lane DB). `output-light-page.png` and `output-dark-page.png` read `Couldn't save Output "Weekly summary": reads.outputs must name other non-insight Outputs of this pipeline (…): "Revenue". Your draft is still here.` The subject is named once and there is one terminator. Both themes render correctly; the draft badge and the Dismiss button are present.
- Step refusal: the running app with a `page.route`-mocked 400 body `Step '<real step id>': operator '??' is not supported`. I checked this against `DraftDiff.scala:298` (`s"Step '${r.key}': $problem"`): it is a real server shape. The client id-to-label mapping and the rendering are real. `step-light-notice.png` and `step-dark-notice.png` read `Couldn't save step "Filter rows": operator '??' is not supported. Your draft is still here.`
- Paths: `/home/matt/Development/helio/.concertino/runs/HEL-1894/evidence/{output,step}-{light,dark}-{page,notice}.png`, plus the throwaway spec `zz-hel1894-visual.spec.ts.txt`.
- Breakpoints, accessibility, console: the notice keeps `role="alert"` and the Dismiss button. The rendered string is no longer than before (one subject phrase removed), and the container already wraps (two-line wrap visible at 1280). No new console-error surface.

Issues: none blocking.

### Overall: PASS

### Change Requests
none

### Non-blocking Suggestions
- `frontend/src/features/pipelines/ui/saveRefusalText.ts:4` redeclares `RefusalSubject` instead of importing the exported `DraftNoticeSubject` (`hooks/draftSaveRequest.ts:25`). Importing it would remove the duplicate type. Drift would currently be caught at the call site by structural typing, so this is not a defect.
- The `"Output"/"Step"` and `"Output"/"step"` kind-word ternaries (`saveRefusalText.ts:20,27`) could share one small lookup.
- The committed `red-run.txt` is a 2015-line full-jest dump (about 130 KB). The failing-test summary alone would have been enough as committed evidence; the full run is already in the durable evidence dir.
- The visual check exercised the colon form only for steps. The sentence-form (bare-prefix) step refusal was not screenshotted. It is the same container and differs only in text, so it does not change the PASS.
