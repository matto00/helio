# HEL-2103: Panel-list error banner is unreadable on gradient dashboard backgrounds

## Description

Found while delivering HEL-2083. The problem predates that change: it comes from the HEL-2029 gradient backgrounds.

When a dashboard's panel list fails to load, the error banner sits directly on the dashboard background. On HEL-2029
gradient backgrounds its text measured 2.12:1 and 3.22:1, below the 4.5:1 minimum. HEL-2083 put this banner on an
opaque plate for image backgrounds only.

## Acceptance criteria

- The banner text meets 4.5:1 on every gradient and texture background, in both themes, at 1280 and 390 px. Measure it
  against the running app.
- Red first: a test that measures the banner's contrast on the worst gradient fails on the current code.
- Image backgrounds keep their HEL-2083 plate, and the default background is unchanged.

## Links

- https://linear.app/helioapp/issue/HEL-2103
- Related: HEL-2083 (image background kind, the plate), HEL-2029 (custom dashboard backgrounds, the scrim)
