# HEL-2235: Edit source settings doesn't say when a re-read was cut at the row limit

## Description

When a REST or Google Sheets source's config is edited and the server re-reads the source, the
`PATCH /api/data-sources/:id` answer can carry `rowCapNotice` (schemas/sources/create-source-response.schema.json).
`EditSourceSettings` (frontend/src/features/sources/ui/EditSourceSettings.tsx) reads only `fetchError` and ignores it, so
a re-read past the row cap looks complete. HEL-2225 fixed the same gap on the Add source forms with a sticky warning
toast (`sources/utils/rowCapNoticeToast.ts`); reuse it here.

origin_kind: followup / origin_ticket: HEL-2225. Priority Medium; labels Bug, Follow-up. (Text relayed by the driver; no
Linear tool in this session.)

## Acceptance Criteria

The ticket lists none of its own; these restate its text and the driver's brief.

- AC1: After an Edit settings save whose answer carries `rowCapNotice`, the user sees that text verbatim as a warning
  toast that stays until dismissed, for a REST source and for a Google Sheets source, although the form closes.
- AC2: The toast is built by the existing `rowCapNoticeToast`; there is no second helper or component.
- AC3: An answer without `rowCapNotice` (tuning-only edit, under-cap re-read) shows no new toast.
- AC4: An answer with `fetchError` behaves as today: the banner stays on the open form and no row-cap toast appears.
- AC5: Every source kind whose edit re-reads the source is accounted for.
- AC6: Frontend only; the create/config-edit response shape does not change.
