## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed HEAD 6820ae7e4c8e42b077204528ba5a98f1997ace30 against live-resolved base ac03389b59d5b7e19b02416202b9cbdd35f46955 (`resolve-review-base.sh`, exit 0). One commit on the branch.

### What I verified (with evidence)
- **Spawn guard**: `assert-cwd.sh` printed `READY ambient=/home/matt/Development/helio branch=bug/draft-save-insight-reads-client-id/HEL-1895`.
- **AC1, backend** (`DraftDiff.scala` L385-398): `readsOk` now takes `key` and builds `s"Output '$key': $m"`. `key` is the clientId for a created Output and the stored id for an existing one (`idKey` match at ~L362-367). `InsightReadsCheck.check` still receives the minted id for the self-read check. Its other message parts list only `offending` ids from the client's own `reads.outputs`, so no minted id can reach the message. The "must not name the insight itself" message cannot fire for a created Output, because the client never knew the minted id. `wc -l DraftDiff.scala` = 443, so the file did not grow (driver addition met).
- **AC1, tests**: I ran `sbt testOnly DraftSaveInsightReadsRefusalSpec DraftSaveLaneRefusalSpec *DraftDiffSpec *DraftSaveApiSpec` on lane DB helio_hel1895 myself: `Total number of tests run: 65 ... succeeded 65, failed 0`, rc=0 (log: main-checkout `.concertino/scratch/HEL-1895/skeptic-sbt.txt`). The created-subject test asserts `'draft-out-1'` and that the message's UUID set equals `{unknown}`. On main the message carries the minted UUID, so the test must fail there. The committed `red-backend-main.txt` shows exactly that (`*** FAILED ***` on the created case, with the existing-subject case labelled as a guard and green). `mutation-backend.txt` reverts the message to `id` and shows the same red.
- **AC2, client** (`draftSaveRequest.ts`): `knownNames` now maps draft Outputs (created and existing) and then saved Outputs to `{kind:"output", name}`, after steps. `subjectNamedBy` picks the earliest id, and `PipelineDraftNotices.tsx` prints `Couldn't save Output "<name>"` for an Output subject. I grepped `frontend/src` and `e2e` for `stepNamedBy` and `.stepName`: no stale consumer is left (the remaining `stepNames` belongs to the unrelated cascade dialog).
- **Jest**: after `npm ci` (exit 0), I ran the full `src/features/pipelines` tree with 3 workers: `Test Suites: 254 passed`, `Tests: 3506 passed`. `npm run typecheck` printed no errors. `eslint --max-warnings 0` on the 5 changed files exited 0. `prettier --check` passed.
- **Red and mutations, frontend**: `red-jest-main.txt` shows `Tests: 8 failed, 20 passed`. `mutations-frontend.txt` covers M1-M4, each turning the targeted case red. The evaluator independently re-ran two of them. The tests check exact rendered strings and the absence of ids (`not.toContain(insight.id/revenue.id)`), so they are not vacuous.
- **Visual** (text-only change inside an unchanged component, with no CSS or class change in the diff): I looked at these persisted screenshots:
  - `/home/matt/Development/helio/.concertino/runs/HEL-1895/evidence/created-dark-page.png` (dark, full page, existing `draft-notice--error` treatment)
  - `/home/matt/Development/helio/.concertino/runs/HEL-1895/evidence/existing-light-notice.png`
  - `/home/matt/Development/helio/.concertino/runs/HEL-1895/evidence/.concertino/scratch/HEL-1895/eval-created-light-notice.png` (created path, distinct name "Fresh summary")
  - `/home/matt/Development/helio/.concertino/runs/HEL-1895/evidence/.concertino/scratch/HEL-1895/eval-existing-dark-375.png` (dark, 375px; wraps cleanly with no overflow)

  The rendered text matches the jest-asserted string character for character. No ids appear, and light and dark parity holds. Disclosure: I did not start my own server run. These screenshots come from real-backend runs by the executor and the evaluator, and my judgment rests on reading them alongside a diff that touches only the notice's text. No mtime-ordering claim is relied on.
- **Scope**: HEL-1894 (the missing period before "Your draft is still here.") is untouched, as the driver required. The spec deltas (`pipeline-draft-save`, `pipeline-draft-mode-ui`) match the behaviour.

### Verdict: CONFIRM

### Non-blocking notes
- The notice repeats its subject: `Couldn't save Output "Weekly summary": Output "Weekly summary": reads.outputs ...`. This is the established HEL-1542 pattern (`Couldn't save step "Sort rows": Step "Sort rows" has ...`) and is out of scope here, but it reads clumsily. It is worth a polish follow-up (strip a leading subject clause from the message when the prefix already names it), possibly together with HEL-1894.
- I agree with the evaluator's tidy-ups: `subjectNamedBy` could be module-private, `KnownEntity` is a redundant alias, the `savedOutputs` default is unused, and the test's `refusal` helper has a redundant template and double cast.
