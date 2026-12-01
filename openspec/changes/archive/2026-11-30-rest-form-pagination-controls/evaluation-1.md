## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed HEAD `83109262ebf69f27afa6ee5ddfc5b87e6d6ea16f` against base `3c2bff1869abacb7f5837a0b5d428bef6462c961` (resolved live).

### Phase 1: Spec Review — FAIL

- AC1 (set/change/clear each style, max requests): PASS. I checked every style in the live app. "None" clears the section, and max requests carries over when the style changes, as the spec requires.
- AC2 (client validation matches the server): PASS on required fields, bounds and the per-style key set. The GUARD test pins the bounds to the schema and the fixture, and the Scala seam spec pins them to `RestPagination`.
- AC3 (no key when unset or cleared, seam test, live stored row): PASS. I re-ran the e2e and it passed (below). I also captured the live infer body: `{"style":"page","pageParam":"p","startPage":0,"pageSize":100,"maxRequests":30}`, trimmed, with no stray keys.
- AC4 (visual check): see Phase 3.
- Tasks: all marked done, and they match the diff. No scope creep. Backend changes are test-only. `DataSourceService.scala` and `helio-mcp/src/httpClient.ts` are untouched (C9).
- **Issue: a planning artifact contradicts the code.** `design.md` "Risks / Trade-offs" says: "The `type=number` input accepts `1e2`/`2.0` → the builder sends the parsed integer, which the parser accepts. Fixture cases pin this." The code does the opposite. `restPagination.ts` `DECIMAL_INTEGER = /^[+-]?\d+$/` rejects `1e2` and `2.0`, and the fixture pins rejection. The fixture note "client-only strictness; no wire form exists for this text" is also wrong: `1e2` has a wire form (100), and the server accepts it. Being stricter in the client is a defensible choice, but it was not declared, and the spec says "reject ... exactly the paging configs the server's paging parser rejects".
- CONSTRAINTS C1-C12: no violation found in the diff.

**The executor's three declared deviations are all acceptable:**
1. Jest red specs committed with the implementation. C6 requires the red run as .txt before implementation code. `e1bf69bda` has `red-jest-pre-implementation.txt` and contains no implementation, so C6 holds. The pre-implementation red is mostly TS2339 (the module does not exist yet), which is weak on its own. The seven recorded behavioural mutations (`mut-*.txt`) cover that gap.
2. Scala spec run with `testOnly` instead of `testFull`. Only a test file was added under `backend/`, with no main-code change. `testOnly` compiles the whole Test config and executed the suite: I re-ran it and 18 tests executed and passed (the new spec plus `RestPaginationSpec`). The sbt-2 caching hazard applies to `test`, not to `testOnly`.
3. Native `min`/`max` omitted. The claim is true: `Preview schema` is a native `type="submit"` for `#add-source-configure-form`, which has no `noValidate`. Native range constraints would block submit with a browser bubble before the field error could render.

### Phase 2: Code Review — PASS (one standards item folded into CR2)

Gates I re-ran fresh in `WORKTREE_PATH`, after `npm ci` at the repo root and in `frontend`:
- `npm run lint`: 0. `npm run format:check`: 0. `npm run typecheck`: 0. `npm --prefix frontend run build`: 0.
- `npm test` with the lane DB env and 3 workers: root 85/85 suites (856 tests), frontend 956/956 suites (11185 tests), all green.
- `sbt -J-Xmx3g testOnly RestPaginationFormSeamSpec RestPaginationSpec`: 18/18, with the hel1468 guard reporting failed=0.
- `check:schemas`, `check:openspec`, `check:scala-quality` and `openspec validate --strict`: all clean.
- Live e2e `e2e/hel1899-rest-form-pagination.spec.ts` against the lane app and `helio_hel1899`: 1 passed. The stored-row read found the row in the lane DB, which also proves the backend writes there. The executor's `e2e-mutation-red.txt` shows the matching red run.

Code quality: one rules module (D1), no duplication, typed discriminated union, and a no-`any` builder with a single cast at the boundary. Comments follow CONTRIBUTING (HEL refs carry their reason). File sizes are within budget (`restPagination.ts` is 234 lines). The `validate` prop on `TestConnectionAffordance` is optional and backward-compatible. Every new code path has a meaningful test.

### Phase 3: UI Review — FAIL

I checked against the running lane app (port 7331, `helio_hel1899`), in both themes, at 1440, 1100, 768 and 390 px, for every style and every error state. Before each result I confirmed there was no foreign dialog and that the page was on port 7331. There was no horizontal overflow at any width. The only console error was the expected 502 from infer against the guard-denied host. That failure surfaces as the existing modal-level InlineError. Invalid configs sent no infer or test request (checked by a request counter in the page). `aria-describedby` points at the error `<p>` id.

**Issue A: a validation error can be invisible.** At 390x844 I set max requests to `101` and scrolled the modal body to the top. Then I pressed the sticky footer's `Preview schema`. The error rendered at y=1258, while the visible body area is y=104-744. Nothing visible happens: no request is sent, focus stays where it was, the view does not scroll, and there is no modal-level message. A sighted user sees a button that does nothing. The same modal already handles this case for the name field: `flagNameInvalid` (AddSourceModal.tsx:87-91) focuses the invalid control. The pagination path skips that.

**Issue B: the section does not follow the form's spacing.** design.md D3 says the section's spacing is "reset to the form's rhythm". The form stack is `gap: var(--space-4)` (16px; AddSourceModal.css:7, comment HEL-830: "form-level field stack reads as card-level breathing room, not a dense-control gap"). `RestPaginationField.css:4` uses `gap: var(--space-2)` (8px, measured live). The result is that an error or hint line sits directly on the next label (see the screenshots). The legend's "(optional)" is also plain legend text. Every other "(optional)" in this form uses the muted suffix (`add-source-modal__optional` / `ui-form-field__optional`).

Evidence, persisted:
- `/home/matt/Development/helio/.concertino/runs/HEL-1899/evidence/.concertino/scratch/HEL-1899/eval/eval-dark-desktop-page-error.png`
- `/home/matt/Development/helio/.concertino/runs/HEL-1899/evidence/.concertino/scratch/HEL-1899/eval/eval-light-phone-page-error.png`
- `/home/matt/Development/helio/.concertino/runs/HEL-1899/evidence/.concertino/scratch/HEL-1899/eval/eval-dark-phone-page-error.png`
- `/home/matt/Development/helio/.concertino/runs/HEL-1899/evidence/.concertino/scratch/HEL-1899/eval/eval-light-desktop-nexturl-error.png`

The measurements behind A and B are DOM values (bounding rects, computed `row-gap`). They do not depend on mtimes.

### Overall: FAIL

### Change Requests
1. **Focus the first invalid pagination field when validation fails.** In `useRestSourceForm.validatePagination` (or in its callers: `AddSourceModal.handlePreview`, `handleCreate`, and the `TestConnectionAffordance` `validate` path), move focus to the first invalid pagination control, following `flagNameInvalid` (AddSourceModal.tsx:87-91). Focusing it also scrolls it into view. One way: `RestPaginationField` exposes the ids it already builds (`${baseId}-${name}`), or the hook returns the first invalid field name and the component focuses it in an effect. Add a jest test proving that a failed preview leaves `document.activeElement` on the invalid control. Show it red under a mutation that removes the focus call.
2. **Use the form's spacing in the pagination section.** In `frontend/src/features/sources/ui/forms/RestPaginationField.css:4`, change `gap: var(--space-2)` to `gap: var(--space-4)`, the `.add-source-modal__form` rhythm, per design D3. Check that the legend's `margin-bottom` still reads correctly. In `RestPaginationField.tsx` (legend), render "(optional)" with the same muted suffix the other labels use, e.g. `Pagination <span className="ui-form-field__optional">(optional)</span>`.
3. **Make the planning artifacts and fixture match the code.** Rewrite the `design.md` "Risks / Trade-offs" bullet on `1e2`/`2.0` to state what the code does: the client accepts only plain decimal integer text, which is stricter than the server, by choice. Add one sentence to the spec delta's "validates paging as the server does" requirement saying the client may also refuse non-decimal integer text that the server would accept as a number. Correct the fixture `note` on the `1e2` and `2.0` cases. `2.0`/`1e2` do have wire forms the server accepts, so "no wire form exists" is false; say instead "client refuses non-decimal integer text; the server would accept the parsed value".

### Non-blocking Suggestions
- Legend versus label hierarchy, the point the executor flagged: the legend renders exactly like a field label (12px / 500 / `--app-text-muted`, measured), so "Pagination (optional)" and "Style" read as two stacked labels. DESIGN.md §3 (Typography, "Eyebrows (section labels)") suggests `.eyebrow` for section labels, but "Query params" and "Headers" in this form use the label style too. This is a visual-judgment call and is left to the skeptic.
- The `mut-*.txt` red files hold only the test output, not the mutation applied. A one-line header naming the mutation would make them self-authenticating.
- Placeholders such as "e.g. 100" sit on optional integer fields whose server default differs or does not exist. Consider showing the actual default where one exists (`pageSize` has none, so a hint may serve better).

Gate note: I re-ran every gate in `WORKTREE_PATH`. `CLEAN_WORKTREE` was not set. I started the servers with `start-servers.sh` (lane env exported in the same command) and stopped them with `stop-servers.sh`. I deleted my test residue by exact id: Connector `9a7c1d3b-e03f-4fa1-a933-5a4783c93ffb` through the API (204), and user `be6f6e1c-f7eb-4e88-8a05-2d0ee24308de` through the canonical `deleteUsersAndFolders` against `helio_hel1899` (re-check: 0 rows).
