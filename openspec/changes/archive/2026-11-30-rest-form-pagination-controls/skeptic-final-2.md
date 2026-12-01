## Skeptic Report — final gate (round 2, skeptic-final-2.md)

I reviewed HEAD `f130012f0137c16b8fe2d4bf439e296f7f1ff222` against the live base `3c2bff1869abacb7f5837a0b5d428bef6462c961` (from resolve-review-base.sh, exit 0). There are 5 commits.

- The spawn-cwd guard returned READY.
- The worktree was clean before and after my review.
- Since the round-1 review (`54d8dbff1`), the only code changes are in `RestPaginationField.tsx`, `RestPaginationField.css` and the `AddSourceModal.pagination.test.tsx` cases. Backend code, the fixture and the seam spec are byte-identical (`git diff --stat 54d8dbff1..HEAD`).

### What I verified (with evidence)

**Round-1 CR1 (eyebrow legend): fixed, not reworded.**
- The `<legend>` now carries `className="eyebrow rest-pagination-field__legend"` with the text "Pagination". The local CSS keeps only spacing (`margin-bottom: var(--space-3)`) and the muted colour, and the type recipe comes from the shared `.eyebrow` utility (`theme/theme.css:685`).
- Computed live (port 7331): the legend is `JetBrains Mono | 10px | 500 | uppercase | 1.4px tracking`, and the "Style" label is `Schibsted Grotesk | 12px | 500`. The legend sits 12 px above the Style row.
- The fieldset's accessible group name is still "Pagination" (snapshot: `group "Pagination"`).
- In the screenshots, "PAGINATION" reads as a section heading, matching the sidebar's RECENT/SCHEDULED eyebrows. It no longer looks like a duplicated field label.

**Orchestrator requirement (malformed integer text is a field error): fixed.**
- Integer fields are now `type="text"` with `inputMode="numeric"`. Live, the Max requests input reports `{type:"text", inputMode:"numeric", value:"5-"}` after real keystrokes.
- **Test connection path** (the round-1 silent-drop path), with fetch and XHR instrumented:
  - zero requests were sent;
  - the field has `aria-invalid="true"` and has focus;
  - the error reads "Max requests must be a whole number from 1 to 100."
- **Preview path**: the same result, with zero requests and no native constraint bubble.
- **Mutation evidence, checked independently.** A node probe in jsdom shows `<input type=number>` given "5-" reads `""`, while `type=text inputmode=numeric` reads `"5-"`. So under the claimed `type="number"` mutation, exactly the 3 optional-field cases would fail (Limit is required, so it still errors as "required"). That matches `red-evidence/mut-badinput-type-number.txt` ("3 failed, 5 passed").

**type="number" to type="text": does it cost anything DESIGN.md requires?** No.
- **Mobile keyboard.** `inputMode="numeric"` still gives the digit keypad. That keypad has no minus key, which is harmless here because every paging bound is at or above 0 (startPage min 0, others min 1).
- **Shared component.** Same shared `TextField`, same class, same 14 px / 32 px box as the neighbouring JSON path field, so touch sizing is unchanged.
- **Accessibility.** There is no DESIGN.md rule requiring `type=number` or the spinbutton role. The label, `aria-invalid` and `aria-describedby` threading are intact.
- **Repo precedent.** `MfaEnrollModal.tsx:141` uses the same text-plus-`inputMode` pattern.

**AC1 (set/change/clear each style plus max requests, create form only).**
- `RestPaginationField` offers a shared `Select` with None plus 5 styles, and per style the field table from `restPagination.ts`, plus Max requests.
- None resets to `EMPTY_REST_PAGINATION_STATE`, and `reset()` clears it.
- Live, I chose Offset and limit and filled its fields. Covered by jest (below).

**AC2 (validation matches `RestPagination.parse` and the schema).**
- I read `RestPagination.scala` myself. Key sets per style, the required fields (nextUrlPath, cursorPath, cursorParam, limit) and the bounds all match `restPagination.ts`: maxRequests 1..100, startPage 0..1000000, pageSize 1..10000, limit 1..10000.
- Trimmed non-empty strings match on both sides.
- The client's strict decimal rule is narrower than the server's, which is documented and acceptable.
- The seam spec and fixture are unchanged since round 1 and were green then. They are byte-identical, so I did not re-run sbt.

**AC3 (body exactly as configured; no key when unset or cleared; live DB row).**
- I re-ran `e2e/hel1899-rest-form-pagination.spec.ts` against the lane servers with `DATABASE_URL=...helio_hel1899` exported in the same command: 1 passed, exit 0 (`.concertino/scratch/HEL-1899/sk2/e2e.txt`).
- It asserts the cursor config on the infer body, the real create body and the stored `data_sources.config` read by exact id.
- It also asserts no `pagination` key at all after choosing a style and then None.

**Gates (fresh).**
- frontend `lint` 0, `typecheck` 0, `format:check` 0.
- jest over `src/features/sources src/features/connectors` with 3 workers: 53 suites / 505 tests passed, exit 0. That is round 1's 501 plus the 4 new malformed-text cases.

**Scope.** There is no backend main-code change and no migration. `DataSourceService.scala` and `helio-mcp/src/httpClient.ts` are untouched.

**AC4 / visual (running lane app, port 7331, before each result: page on 7331, no foreign dialog).** Screenshots, persisted:
- `/home/matt/Development/helio/.concertino/runs/HEL-1899/evidence/.concertino/scratch/HEL-1899/sk2/sk2-dark-desktop-error.png`
- `/home/matt/Development/helio/.concertino/runs/HEL-1899/evidence/.concertino/scratch/HEL-1899/sk2/sk2-light-desktop-error.png`
- `/home/matt/Development/helio/.concertino/runs/HEL-1899/evidence/.concertino/scratch/HEL-1899/sk2/sk2-light-phone-error.png`
- `/home/matt/Development/helio/.concertino/runs/HEL-1899/evidence/.concertino/scratch/HEL-1899/sk2/sk2-dark-phone-error.png`

What they show:
- Light and dark are at parity. Legend and label colours are both the muted token (light rgb(100,94,86), dark rgb(170,164,156)). The error state uses the shared FormField error idiom in both themes.
- At 390 px, 0 fieldset descendants extend past the viewport, and the document scrollWidth is 390.
- The executor's `final1-dark-desktop-none.png` (None state) shows the eyebrow over a single Style select, which reads correctly.
- Nothing here rests on mtime ordering.

### Verdict: CONFIRM

### Non-blocking notes
- The eyebrow has 16 px above it (form row gap) and 12 px below it to Style. That grouping is right, but slightly tight for a section heading. A touch more space above would separate it more clearly from JSON path. This is polish only.
- The round-1 notes still stand: placeholders that state the server default without "e.g.", and the pre-existing stale test-connection error.
- `evaluation-2.md` reviewed `54d8dbff1`, not the current HEAD. No evaluator pass covers `05bac95ec`/`f130012f0`. This gate re-ran the gates on HEAD itself.
- Housekeeping:
  - The throwaway connector `2946646d-2a74-467f-98a7-a72826591fa7` was deleted (204).
  - User `5d04774f-21fe-4861-b642-538327d33882` was deleted from `helio_hel1899` by exact id and email via `buildUserDeleteSql` (re-check: 0 rows).
  - The servers were stopped with stop-servers.sh.
