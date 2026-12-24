## Context

`EditSourceSettings.send()` (`frontend/src/features/sources/ui/EditSourceSettings.tsx`) awaits `patchSourceConfig`,
whose result type `EditSourceResult` already declares `rowCapNotice?: string`. It branches on `fetchError`: set, the form
stays open with a banner; not set, it calls `onClose()`. `rowCapNotice` is never read.

What the server can send on a config edit, read from `SourceConfigEditService.scala` and `CreateSourceEnvelope.scala`:

| Source / edit | Re-read? | `rowCapNotice` possible? |
| --- | --- | --- |
| REST, data-shaping, no `pagination` | yes | yes, when the read found more rows than the effective cap |
| REST, data-shaping, with `pagination` | yes | no (`RestSchemaInference`: page one is not the size, count withheld) |
| Google Sheets (a `rest_api` source), parameters | yes | yes, same path as REST |
| SQL, `query` | yes | no (inference samples rows and measures no total) |
| any, tuning only (`rowCap`, `maxResponseBytes`, ...) | no | no (`plain(saved)`) |
| BigQuery, GCS, S3 | refused with 400/403 | no |

The envelope sets either `fetchError` (both `Left` branches, and the edit service's own recover) or `rowCapNotice` (the
success branch). They never arrive together.

## Goals / Non-Goals

**Goals:** show the edit answer's `rowCapNotice` verbatim, with the existing helper and toast.

**Non-Goals:** backend, schema or wording changes; a notice for edits that read nothing; other source kinds.

## Decisions

### D1. Push `rowCapNoticeToast(result.rowCapNotice)` on the success branch, before `onClose()`

The form closes on success, so the message has to outlive it. The sticky warning toast (`duration: 0`) lives in the store
and is what the Add source forms use (HEL-2225 D1), so a user reads the same sentence in the same place. `useToast().push`
dispatches to the store, so the toast appears even when the form unmounted while the save was in flight.

The push is keyed on the field, not on the source kind: the table above shows which kinds can send it, and a kind check in
the client would be a second copy of that rule.

It belongs on the no-`fetchError` branch only. The server never sends both, and on a `fetchError` no read succeeded, so
there is no row count to talk about; the open form's banner stays the one message.

No success toast is added. Today a successful edit simply closes the form.

Alternatives considered:
- **Keep the form open with an inline notice.** It changes the flow of a successful save, and the panel already remounts
  the form per source, so the notice would vanish on navigation.
- **Dismiss the earlier notice when a later edit reads under the cap.** The text is dated ("held N rows when its schema
  was inferred"), and it is what a user acts on. Tracking toast ids across form mounts is not worth it; HEL-2225's toast
  behaves the same way.

### D2. Reuse the helper unchanged

`rowCapNoticeToast` already returns null for an absent or empty notice. Only its doc comment changes, because it says
"a create answer's".

### D3. Proof

- **Red first (jest):** in a new `EditSourceSettings.rowCapNotice.test.tsx` that renders the real form and store with
  only the network mocked: a REST endpoint edit and a Sheets range edit whose answers carry a notice put exactly one
  toast in the store (`warning`, verbatim text, `duration: 0`), and `onClose` is called. One case unmounts the form while
  the PATCH is in flight. Guards, green on base and labelled so: no notice pushes no toast; `fetchError` alone keeps the
  form open and pushes no toast.
- **Red first (e2e):** one spec, `e2e/hel2235-edit-source-row-cap-notice.spec.ts`, edits a REST source and a Sheets
  source in the running app. As in HEL-2225, no real over-cap read is possible in CI (egress guard, no Google grant), so
  the PATCH goes to the real backend with `route.fetch()` and the page gets that answer with `fetchError` removed and
  `rowCapNotice` added. It asserts the notice is visible after the form closed.
- **The other half of the seam (backend guard test, no backend code change):** `CreateSourceEnvelopeSpec` covers the
  envelope, but no test shows a config edit's answer carrying the field. `SourceConfigEditReinferSpec` gains one guard,
  green on base: an endpoint edit to its existing 1,500-row fixture answers with a `rowCapNotice` naming 1500 and the
  cap and no `fetchError`, and an edit to the failing fixture answers with `fetchError` and no `rowCapNotice`. It must
  turn red when `rowCapNotice` is dropped from the envelope.
- **Mutations:** drop the push; replace the text with a constant; drop the sticky duration at the call site; push on the
  `fetchError` branch from a constant. Each turns a named test red.
- **UI:** the toast after an edit in light and dark at desktop and 390px against the running app, and its live-region
  announcement compared with the Add source one (same component, same variant).

## Risks / Trade-offs

- An earlier notice stays up until dismissed, even after an edit that fixes it. Accepted (D1).
- HEL-568 (S3) merged while this ran; main is merged in and the table's S3 row was checked against the code.

## Planner Notes

- Self-approved: success-branch push, no success toast, no kind check. All are reversible frontend-only choices inside an
  existing primitive.
