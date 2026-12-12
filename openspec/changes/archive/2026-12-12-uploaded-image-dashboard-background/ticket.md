# HEL-2083: Uploaded-image dashboard background kind

## Description

HEL-2029 shipped gradient and texture backgrounds per dashboard (slice A). This adds a third kind: a background image the user uploads.

What it needs:

* Cover and fit modes.
* An always-on scrim, so panels stay readable over any image.
* Reuse of `/api/uploads/image`, with a check that the caller owns the upload.
* A seam test for what the share view exposes.
* Dashboard backgrounds added to HEL-2024's image-reference check.

Estimated at about 2 Concertino rounds. The owner chose to make this a standalone ticket on 2026-12-11.

## Owner ruling 2026-12-12 (ticket drift, `escalation.answered` proceed-with-restated-scope)

HEL-2024 has not been built (Backlog, blocked by HEL-552): no unused-image deletion pass or reference check exists on
main. The last bullet above is restated as:

* Store the background as a bare `uploadId` in `canvas` (one JSON path HEL-2024's check can match).
* No deletion red test in this PR.
* One Linear comment on HEL-2024 naming `dashboards.appearance -> canvas -> uploadId` as a reference site its check must
  cover (posted by the orchestrator at Setup, 2026-12-12).

## Acceptance criteria

1. A dashboard appearance accepts `canvas: {"kind": "image", "uploadId": <uuid>, "fit": "cover" | "contain"}`; an
   invalid image canvas is a `400` naming the field, never clamped or coerced.
2. Every write that persists a dashboard appearance (PATCH by owner and by editor, import, duplicate, patch-set apply,
   rollback and undo, and any other path found by enumeration) accepts an image canvas only when its `uploadId` names
   an upload owned by the DASHBOARD OWNER, checked server-side on that write; otherwise `400` with one fixed message
   that does not reveal whether the upload exists.
3. The app paints the image in cover or contain mode, and panels get an always-on scrim over an image background;
   panel text meets the HEL-2029 contrast floors over any image, in both themes, at 1280 and 390 px.
4. The share view's `dashboardBackground` carries an image canvas built field by field (`kind`, `uploadId`, `fit`
   only); a seam test pins exactly what owner, share-token and anonymous public callers receive, and the share view
   paints the image through the existing public `/api/uploads/image/:id` route.
5. Schema, seam fixtures (`shared-test-fixtures/dashboard-background/`) and client ship together.
6. The editor lets the owner upload and choose an image background and its fit mode.
