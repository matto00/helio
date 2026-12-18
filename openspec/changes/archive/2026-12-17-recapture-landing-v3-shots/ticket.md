# HEL-1591: Recapture landing-page screenshots on the design-language v3 app shell

## Description

HEL-1562 ships the marketing landing page with real Helio captures, made by its checked-in capture pipeline
(`scripts/landing-captures/`). Those captures were taken before HEL-1571 (DESIGN.md v3) merged. v3 changed the app
shell (rail + tabs instead of the sidebar), made sans the default heading face, and changed the dark canvas to
`#0f0e0d`. So the landing page shows a shell the app no longer has.

The owner chose on 2026-10-13 to ship HEL-1562 with the pre-v3 captures and recapture in this follow-up, so the landing
page doesn't promise a UI the app no longer has.

## What

- Re-run HEL-1562's checked-in capture pipeline against current `main`, in light and dark, for all six reel cases and
  the build section.
- Re-measure the panel rectangles (hotspots and veils). If the v3 shell changes the content area's width or breakpoint,
  rebuild the layouts so all six boards still share one arrangement.
- Regenerate the OG image from the new captures.

## Acceptance criteria

- [ ] Every landing capture shows the v3 shell (rail + tabs) in both themes, produced by the checked-in pipeline (no
      hand edits).
- [ ] Hotspot and veil rectangles match the new captures: clicking each panel outlines that panel in all six cases,
      checked by a test or a recorded check.
- [ ] The OG image is regenerated from a v3 capture.

## Driver additions (verified as claims, binding unless corrected)

- Captures come from the checked-in pipeline only, run against current main. If the pipeline is broken on current
  main, fix the pipeline in this PR and say so.
- The hotspot check must be able to fail: it asserts it found the expected number of panels before comparing.
- Seed data stays fake and generic: no real names, emails or third-party brand data beyond what the pipeline's
  fixtures already hold.
- The PR states how many bytes the landing assets grew or shrank.
- Check whether any reel case shows surfaces changed since the old captures (HEL-2161 Google sign-in button, HEL-1875
  AI-generated notices, HEL-1026 table overflow scrollers, HEL-2043 assistant proposals).

origin_kind: followup
origin_ticket: HEL-1562
