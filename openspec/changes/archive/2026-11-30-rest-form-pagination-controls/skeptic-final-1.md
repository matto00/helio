## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed HEAD `54d8dbff127affd8fe094735372385b304cb6339` against the live base `3c2bff1869abacb7f5837a0b5d428bef6462c961` (resolve-review-base.sh, exit 0). There are 3 commits and 39 files. The worktree was clean apart from the untracked evaluation-2.md.

### What I verified (with evidence)

- **AC1 (set/change/clear each style + max requests, create form only).**
  - `RestPaginationField.tsx` renders a shared `Select` (None plus the 5 styles) and, per style, the field table from `restPagination.ts`, plus Max requests for every style.
  - "None" resets the state to `EMPTY_REST_PAGINATION_STATE` (`useRestSourceForm.ts` `setPaginationStyle`), and `reset()` clears it.
  - Live in the lane app, I drove Page number and then Offset and limit, set values, and changed them. Running jest on sources and connectors gave 53 suites / 501 tests passing, exit 0. That run includes the RestApiForm, AddSourceModal, hook and TestConnectionAffordance pagination tests.
- **AC2 (client validation = `RestPagination.parse` = schema).**
  - I read `RestPagination.scala` myself. Per-style key sets, required `nextUrlPath`/`cursorPath`/`cursorParam`/`limit`, trimmed non-empty strings, and the bounds maxRequests 1..100 (default 20), startPage 0..1000000, pageSize 1..10000 and limit 1..10000 all match `restPagination.ts`.
  - The client builder walks only the current style's fields, so it cannot send a key the server would reject as unknown.
  - The client's strict decimal rule (refusing `1e2`, `0x10`, `2.0`) is narrower than the server and is documented in design.md Risks. Every config the client accepts, the server accepts.
  - `restPagination.guard.test.ts` pins the bounds to both the fixture and `schemas/sources/data-source.schema.json`.
  - I re-ran `RestPaginationFormSeamSpec` myself (`sbt -J-Xmx3g testSelected ...`): 3 succeeded, 0 failed. It asserts parse/toJson on every `wire` case and a `Left` naming the field on every `wireIfSent`.
  - The jest seam test over the same 69 fixture cases is green. The red/mutation evidence files (`red-evidence/mut-*.txt`, `red-scala-fixture-mutation.txt`) each show the named suite failing.
- **AC3 (body exactly as configured; no key when unset or cleared; live stored row).**
  - I re-ran `e2e/hel1899-rest-form-pagination.spec.ts` against the lane servers and lane DB (`DATABASE_URL=...helio_hel1899` exported in the same command): 1 passed, exit 0.
  - It asserts the cursor config on the infer body, on the real (unmocked) `POST /api/sources` body, and on `data_sources.config` read by exact id. For a style set and then cleared to None, it asserts no `pagination` key in any of the three.
  - Independently, in the live app, a test-connection request body captured from the page was `{"connectorId":...,"endpoint":"/v1/items","method":"GET","pagination":{"style":"offset","limit":50}}`.
  - Invalid values blocked infer (no `/api/sources/infer` request sent), field errors rendered, and focus moved to the first invalid field (`Limit`).
- **Gates.** frontend `lint` exit 0, `typecheck` exit 0, `format:check` exit 0 (outputs in the main checkout's `.concertino/scratch/HEL-1899/sk-*.txt`).
- **Scope.** There is no backend main-code change and no migration. The only backend file is the test spec. `DataSourceService.scala` and `helio-mcp/src/httpClient.ts` are untouched.
- **AC4 / visual (running lane app, port 7331, both themes, 1440 and 390 px).**
  - Screenshots:
    - `/home/matt/Development/helio/.concertino/runs/HEL-1899/evidence/.concertino/scratch/HEL-1899/sk-dark-desktop-page.png`
    - `.../sk-dark-desktop-error.png`
    - `.../sk-light-desktop-error.png`
    - `.../sk-light-phone-error.png`
    - `.../sk-dark-phone-error.png`
    - `.../sk-dark-badinput-preview.png`
  - Every row is the shared `FormField` + `Select`/`TextField`, and the CSS uses only tokens.
  - Error states render in both themes. Light and dark are at parity. At 390 px nothing inside the fieldset extends past the viewport (0 elements with right > 390.5, document scrollWidth 390).
  - The section legend fails, see CR1.

### Verdict: REFUTE

### Change Requests

1. **The fieldset legend is styled as a field label, so the section has no hierarchy. DESIGN.md says section labels are eyebrows.**
   - **Where:** `frontend/src/features/sources/ui/forms/RestPaginationField.css` (`.rest-pagination-field__legend`, lines 11-17). Its recipe is a byte-for-byte copy of `.ui-form-field__label` (`shared/ui/FormField.css:11-15`: `--text-xs`, `--weight-medium`, `--app-text-muted`).
   - **Measured live:** the legend and the "Style" label right below it compute identically (`12px | 500 | rgb(170,164,156) | Schibsted Grotesk | none | normal`) and sit 8 px apart.
   - **Effect:** in every screenshot, "Pagination (optional)" reads as a field label with no control, stacked on top of "Style". It looks like a duplicated label, not a group heading. The effect is worst with "None" selected, where the section is just two labels over one select.
   - **The rule:** DESIGN.md §Type says "Eyebrows (section labels): mono, `--text-micro`, uppercase, tracked `--eyebrow-tracking`. Use the `.eyebrow` utility". The sources feature already titles its sections that way (`SourceDetailPanel.tsx:281-291`, `EmptySchemaAffordance.tsx:76`).
   - **Fix:**
     - Give the `<legend>` the `.eyebrow` recipe. Keep it a real `legend` for the accessible group name.
     - Drop or restyle the "(optional)" suffix so it stays legible under the eyebrow's uppercase. "None" already says the section is optional.
     - Give the legend enough separation from the Style row that it reads as a heading above the group, not a sibling label.
   - **This settles the open question:** eyebrow, not field-label. Re-screenshot both themes at desktop and 390 px.

### Non-blocking notes

- **Test connection can silently drop malformed Max requests text.**
  - Browser `type="number"` input such as `5-` gives `value === ""` with `validity.badInput === true`. `validateRestPagination` sees an empty optional field, so the test request goes out without `maxRequests` and shows no field error. Captured live, see the body above.
  - Preview, and therefore create, is protected only by the browser's native constraint bubble ("Please enter a number.", `sk-dark-badinput-preview.png`). That bubble is a different error idiom from the FormField errors.
  - Low impact: test never follows pages, and create cannot receive it.
  - A cheap fold-in alongside CR1: treat `validity.badInput` as the field's range error.
- Placeholders that state the server default without "e.g." (`page`, `1`, `offset`, `limit`, `20`) can read as filled values at a glance. This follows design D3 and is consistent, so it is acceptable as is.
- The stale "Could not resolve host" test-connection error remains visible after later edits. This is pre-existing behaviour and not introduced here.
- Gate-hygiene: none. No evidence in this review rests on mtime ordering.
