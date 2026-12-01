## Evaluation Report — Cycle 2 (evaluation-2.md)

Reviewed HEAD `54d8dbff127affd8fe094735372385b304cb6339` (cycle-2 commit `54d8dbff1` over `83109262e`), base `3c2bff1869abacb7f5837a0b5d428bef6462c961`.

### Phase 1: Spec Review — PASS

- **CR3 (artifacts match the code): fixed.**
  - `design.md` "Risks / Trade-offs" now states the strict-decimal rule (`/^[+-]?\d+$/`), says it is stricter than the server, and says this is by choice.
  - The spec delta adds one MAY sentence allowing the form to refuse non-decimal integer text that the server would accept. `openspec validate --strict` passes.
  - The fixture notes are corrected: 16 notes now read "client refuses non-decimal integer text; the server would accept the parsed value", and 4 (`abc`) read "not a number; the server would reject it too". Only the notes changed, so the Scala seam spec's inputs are the same.
- **`evaluation-1.md` committed into the change dir: acceptable.** That directory is the canonical home for evaluation reports, and the archive already holds 1638 `evaluation-*.md` files. The report I write now (`evaluation-2.md`) is untracked until the executor or orchestrator commits it.
- Every AC from cycle 1 still holds. I found no scope creep and no violation of C1-C12.

### Phase 2: Code Review — PASS

Gates I re-ran fresh in `WORKTREE_PATH` (the lockfiles are unchanged since the cycle-1 `npm ci`):
- lint 0, format:check 0, typecheck 0, `npm --prefix frontend run build` 0. `check:openspec` is clean.
- `npm test` with the lane DB env and 3 workers: root 856/856, frontend 11186/11186 (one more than cycle 1: the new focus test).
- `sbt -J-Xmx3g testOnly RestPaginationFormSeamSpec RestPaginationSpec`: 18/18, with hel1468-guard reporting failed=0.
- Live e2e `e2e/hel1899-rest-form-pagination.spec.ts` against the lane app and `helio_hel1899`: 1 passed.

**The executor skipped the Scala spec and the e2e re-run: acceptable in substance.** The only change touching those tests' inputs is fixture `note` text, which neither reads, and the Scala spec has no other changed input. I re-ran both anyway, and both are green.

**CR1 code review.** On failure, the hook records `{field, nonce}` for the first invalid field. `RestPaginationField` then focuses `${baseId}-${field}` in an effect. The nonce makes a repeat failure on the same field fire again. The prop is required, and its only caller passes it. No pagination is sent on a failed validation.

The new jest test proves focus moves to Limit, the first invalid field, and then to Max requests after Limit is fixed. Recorded evidence:
- `red-focus-before-implementation.txt`: 1 failed.
- `mut-no-focus.txt`: records the mutation ("removed the focus() call") and 1 failed.

The red evidence is a single summary line, which is thin. The new test's assertions would fail without the effect, so I accept it.

### Phase 3: UI Review — PASS

Checked on the running lane app (port 7331). Before each result I confirmed there was no foreign dialog. The repro is the cycle-1 scenario: at 390x844, modal body scrolled to the top, then press the sticky "Preview schema".

- **Dark theme, Page number, max requests 101:**
  - Focus lands on "Max requests" (y=621-653). The error is at y=661-676. Both are inside the visible body area (y=104-744).
  - No request is sent (XHR counter 0).
- **Light theme, Cursor with empty fields:**
  - Focus lands on "Cursor path", the first invalid field (y=433). All three errors are visible.
  - No request is sent.
- **The "Test connection" path:** focus also moves to "Cursor path", and no request is sent.
- **CR2:** the fieldset `row-gap` is measured at 16px, which matches the form. The legend's "(optional)" now uses the muted `ui-form-field__optional` suffix, the same as "JSON path (optional)".
- There were no console errors during the flows.

Evidence (persisted):
- `/home/matt/Development/helio/.concertino/runs/HEL-1899/evidence/.concertino/scratch/HEL-1899/eval2/eval2-dark-phone-focus.png`
- `/home/matt/Development/helio/.concertino/runs/HEL-1899/evidence/.concertino/scratch/HEL-1899/eval2/eval2-light-phone-focus.png`

Positions and gaps are DOM measurements. Nothing rests on mtimes.

### Overall: PASS

### Non-blocking Suggestions
- The legend still uses the field-label style rather than `.eyebrow`. That is a visual-judgment call, so I leave it to the skeptic, as in cycle 1. With the 16px rhythm now in place, the legend's 8px `margin-bottom` groups it visually with "Style".
- Red evidence files would be more self-authenticating with the failing test name and assertion message, not just the summary count.

Housekeeping:
- Servers were started with `start-servers.sh` (lane env exported in the same command) and stopped with `stop-servers.sh`.
- Residue deleted by exact id: Connector `dcdf7ef3-e85d-4ecd-8bca-63b5b4393799` (204), and user `9cc2d660-299f-4546-b95c-7d3711a80369` through `deleteUsersAndFolders` in `helio_hel1899` (re-check: 0 rows).
