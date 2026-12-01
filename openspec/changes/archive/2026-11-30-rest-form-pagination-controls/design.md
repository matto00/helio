## Context

See proposal.md for the why. Current state, verified at 3c2bff186:

- `RestApiForm.tsx` is purely presentational over `useRestSourceForm` (HEL-827 D5). The hook's
  `buildRestSourceConfig()` is the single composer for all three wire paths: `TestConnectionAffordance` (test),
  `AddSourceModal.handlePreview` (`inferFromJson`, `POST /api/sources/infer`) and `handleCreate`
  (`createRestSource`, `POST /api/sources`). `RestApiConfigBody` (`services/dataSourceService.ts`) has no
  `pagination`.
- The server's paging parser is `RestPagination.parse` (`backend/.../domain/connectors/RestPagination.scala`). It
  trims strings and requires them non-empty, takes whole numbers within bounds, rejects unknown keys per style, and
  `toJson` writes back exactly the keys that were present. Bounds: `maxRequests` 1..`MaxMaxRequests`(100), default
  `DefaultMaxRequests`(20), plus literals in `parse`: `startPage` 0..1000000, `pageSize` 1..10000 and `limit`
  1..10000. The schema `$defs.RestPagination` in `schemas/sources/data-source.schema.json` carries the same bounds.
- Infer and test validate `pagination` but never follow it (spec: "Only pipeline runs page"), so sending it on
  infer/test is harmless and gives server validation early.

## Goals / Non-Goals

**Goals:** the form sets, changes and clears paging before create. Client validation equals the server's. No key
is written when paging is unset. The client/server agreement is pinned by a seam test, not by prose.

**Non-Goals:** editing existing sources (HEL-1907), rendering `pagingNotice`, any backend behaviour change. Only
test files are added under `backend/`.

## Decisions

**D1. One client paging module owns the rules.** New `frontend/src/features/sources/pagination/restPagination.ts`
exports the style list, a per-style field table (`name`, `kind: "string" | "integer"`, `required`, `min`/`max`,
label, help text) and two pure functions over a form-state value `{style: "" | Style, values: Record<string,
string>}`:
- `validateRestPagination(state)` returns per-field error messages.
- `buildRestPagination(state)` returns the wire object or `undefined`.

The builder walks ONLY the current style's field table (plus `maxRequests`), trims strings, converts integers with
`Number`, and omits empty optional fields. So a value typed under another style can never leak (spec scenario).
Integers count as valid when the trimmed text parses to a finite whole number within bounds; an empty optional is
omitted. Alternative rejected: validating inside the component, because it can't be tested against the fixture
without rendering, and it would split the rules across three call sites. The validator, like the builder, walks
ONLY the current style's fields plus `maxRequests`, so a hidden invalid value left under a previous style never
blocks submission. `maxRequests` is section-level, not per-style: it survives a switch between two real styles
(it is valid for every style, so this never sends a key the new style rejects), and "None" clears it with
everything else. A fixture case and a spec scenario pin this.

**D2. State lives in `useRestSourceForm`.** Add `pagination` state, setters `setPaginationStyle(style | "")` and
`setPaginationValue(name, value)`, and include it in `reset()`. `buildRestSourceConfig()` spreads
`...(p ? { pagination: p } : {})`, the same conditional-spread idiom the hook already uses for `rootSelector` and
the others. So all three wire paths carry the same shape. Choosing "None" clears both style and values, so
re-choosing a style starts empty. Switching between two real styles keeps the values map (harmless per D1), so
toggling back does not lose typing. Add `validatePagination(): boolean`, which computes the errors into hook
state for the form to render. `handlePreview` calls it first and sends nothing when it fails. `handleCreate`
calls it as a belt-and-braces check (the form is not editable after preview, so no test is spent on that path).
The test trigger is gated through a new optional prop on the shared `TestConnectionAffordance`
(`validate?: () => boolean`, called before `testConnection`, defaulting to always-true), so `SqlTab` and
`ConnectorsPage` are unchanged. `RestApiForm` passes `form.validatePagination`, and a test proves an invalid config
sends no `POST /api/sources/test`. `RestApiConfigBody` gains `pagination?: RestPaginationBody`, a
discriminated union typed from the schema's five variants.

**D3. UI, per DESIGN.md.** A new `RestPaginationField.tsx` (plus CSS only if tokens require it), rendered by
`RestApiForm` after the root selector and before the test-connection affordance:
- The section is a `fieldset` whose visible `legend` "Pagination" uses the shared `.eyebrow` section-label recipe
  (DESIGN.md §Type; final-gate round 1), so it reads as a group heading above the Style row and assistive technology
  announces the grouping. "None" states that paging is optional, so the legend carries no "(optional)" suffix. The
  fieldset's border/spacing is reset to the form's rhythm with existing tokens only.
- Every row uses the shared `FormField` (DESIGN.md §6, "the one form-row recipe"). It passes `label`, `optional`
  for optional parameters, `hint`, `error`, `errorId` and `hintId`, and the control carries `aria-invalid` and
  `aria-describedby` threaded from those ids.
- The first row is the style, a shared `Select`. Options: "None" (default) plus a human label per style, e.g. "Link
  header", "Next URL in body", "Cursor", "Page number", "Offset and limit". Its `hint` is one short help line for
  the chosen style.
- The style's parameters are shared `TextField`s. Integer fields are `type="text"` with `inputMode="numeric"`, not
  `type="number"`: a number input turns malformed text such as `5-` into an empty value, which validation would
  silently treat as an omitted optional field (final-gate round 1). Each
  has a placeholder showing the server default where one exists (e.g. `page`, `1`, `offset`, `limit`, `20`).
- Max requests is shown for every style.

This form has no per-field error pattern today: RestApiForm shows no field errors, and AddSourceModal has only a
modal-level `InlineError` plus `aria-invalid` on the name field. These pagination rows are its first per-field
errors, and they use `FormField`'s error slot rather than a hand-rolled one. Clearing is choosing "None", which
has no separate button and so takes no extra tap target. No new tokens. Phone width must not overflow the modal.

**D4. Seam test, red-first.** New `shared-test-fixtures/rest-pagination-form.json`:
- `limits`: maxRequests min/max/default, startPage, pageSize, limit.
- `cases`: each case has `{name, state, expect: {wire} | {errorField, wireIfSent}}`. They cover every style, every
  optional key present and absent, trimming, the five "None"/clear/switch cases (no key), and every bound at min,
  min-1, max, max+1 and a non-integer. `wireIfSent` is the object a composer without validation would send.

Consumers:
- Jest `restPagination.seam.test.ts`: for each case, the builder yields exactly `wire` (`toStrictEqual`, so a stray
  key or a default block fails) or the validator flags `errorField`.
- Scala `backend/src/test/scala/com/helio/domain/connectors/RestPaginationFormSeamSpec.scala`: `parse(wire)` is
  `Right` and `toJson` of it equals `wire`, and `parse(wireIfSent)` is `Left` naming `errorField`. It also checks
  `limits` against `RestPagination.DefaultMaxRequests`/`MaxMaxRequests`, and checks the bound cases prove the
  literal bounds.
- Jest guard `restPagination.guard.test.ts` (labelled GUARD, `referenceMarks.guard.test.ts` precedent): the
  module's bounds equal the fixture `limits` and the schema `$defs.RestPagination`/`PaginationMaxRequests`.

So any of the three sources (client module, schema, Scala parser) drifting turns a test red. Each test must be
shown red by a recorded mutation.

**D5. Live stored-row proof (AC 3).** Ground truth: `createRestWithConfig` (SourceService.scala:295-314) inserts
the `data_sources` row BEFORE fetching. A guard-denied or failed fetch becomes `fetchError` in a 200 envelope
(CreateSourceEnvelope.scala:48-54), and the row remains (cleanup runs only on a failed Future, L70-78). So create
persists the config even with the unchanged egress guard. The only UI blocker is infer, which `handlePreview` must
pass before the create step is reachable.

The plan, a Playwright spec in the lane app:
1. Create the Connector through the API, with a base URL the unchanged guard denies.
2. Drive the real form. Intercept ONLY `POST /api/sources/infer` with `route`: assert its request body's
   `pagination`, then fulfil it with a small inferred-fields response.
3. Let the real `POST /api/sources` reach the lane backend (`waitForRequest`, never fulfilled), and assert its
   body.
4. Read `data_sources.config` by exact id in `helio_hel1899`, for a paged source and an unpaged one (no
   `pagination` key).
5. Clean up the source and Connector by exact id.

The guard is never weakened. A test-only route spec on the real precedent (`DataSourceRoutesSpec`
`routesWith(successConnector(...))`, which already posts infer with `pagination` at L1197-1223) is a fallback ONLY
if this live path is shown, with recorded evidence, not to work. The PR states which path was used. Note: with
`pagination` set, infer withholds `observedRowCount` and `pagingNotice` by HEL-1013 D8. That is intended, and the
client renders neither.

## Risks / Trade-offs

- [The hook grows] → paging state is a single object, and the rules live in the pure module (D1).
- [Integer fields are free text, so the user can type `1e2`, `2.0`, `0x10` or `5-`] → the client accepts only plain decimal integer
  text (`/^[+-]?\d+$/` after trimming) and refuses the rest with the field's range error. This is stricter than the
  server, which would accept the parsed value, by choice: every config the form accepts is one the server accepts,
  and what the user typed is what is sent. Fixture cases pin the refusal.
- [Sibling lanes] → no touch of `DataSourceService.scala` (HEL-1898) or `helio-mcp/src/httpClient.ts` (HEL-1163).

## Planner Notes

- Self-approved: put paging on all three wire paths (D2), because the server validates there and never follows.
- Self-approved: "None" in the select is the clear affordance (D3).
- Scope restated by the owner ruling on the ticket-drift escalation; edit-config is HEL-1907.
- No migration (latest V149 unchanged); test-only backend files only.
