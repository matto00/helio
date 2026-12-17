# HEL-450: Execute Android Chrome device test plan; log defects

## Description

`notes/mobile-pwa-handoff.md` §6 is written iOS-first, but the PWA also ships to Android Chrome (which, unlike iOS
Safari, honours the Web App Manifest install prompt and a shared cookie jar). The v1.5 mobile work was never run on
Android. This ticket runs an Android Chrome equivalent of the §6 plan and records defects.

Relevant surfaces: `frontend/src/pwaConfig.ts` (manifest), `frontend/src/shared/chrome/BottomNav.tsx`,
`frontend/src/features/panels/ui/grid/MobilePanelStack.tsx` (the ticket's path `features/panels/ui/MobilePanelStack.tsx`
is stale; premise validation found the file under `ui/grid/`). The ticket names `beforeinstallprompt` as handled in
`pwaConfig.ts`; it is not handled anywhere in `frontend/src` (premise validation, `git grep`), which this run records.

## Owner ruling (2026-12-17, verbatim choice: "Emulation lane (Recommended)")

A lane runs the plan in Playwright Android Chrome emulation (Pixel viewport, touch, Android UA) and records the steps
that need a real phone (the install prompt, the real keyboard). The owner runs those later on a device; they do not
block the release. This ruling replaces the ticket's "physical Android phone" dependency for this run.

## Scope (as executed under the ruling)

- Run the §6 flow in Android Chrome emulation (at least Pixel 7, portrait and landscape, light and dark) against a
  production build (`vite build` + `vite preview`) and a lane-private database: password login, read every
  `PanelKind`, rotate.
- Record Google OAuth login, the native install prompt / A2HS, standalone launch, icon and splash as
  NEEDS-REAL-DEVICE steps with exact instructions for the owner.
- Inspect the built manifest and the `theme-color` meta tags in both themes; record whether `beforeinstallprompt`
  is wired (code, plus whatever emulation can observe).
- Run §6 item 4 (layout-corruption check), item 5 (sizing check) and item 6 (switcher check) in emulation.
- Capture console and network output where something looks wrong.
- Log each defect discretely: device profile and Chromium version, repro, expected vs actual, screenshot, suspected
  area, BUG / Medium+ / MINOR label, and any iOS/Android divergence.

## Acceptance criteria

- §6 flow executed in Android Chrome emulation; a per-step pass/fail table records each step as EMULATED or
  NEEDS-REAL-DEVICE.
- Install-prompt/A2HS behaviour recorded: what the code wires, what emulation observed, and the real-device steps.
- Defects recorded as a structured list for the fix-batch ticket (HEL-354), with divergences from iOS noted; raised
  to the driver as follow-up triage (the driver files them).
- Evidence: screenshots, Chromium/Playwright versions, and runner-written output (Playwright JSON reporter).
- No product code changes.

## Out of scope

- Fixing defects (fix-batch ticket).
- iOS (HEL-445).
- Running the NEEDS-REAL-DEVICE steps (owner, later, on a device).
