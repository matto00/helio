## Why

The owner asked (2026-12-22) to stop tracking `notes/`: 8 historical docs last changed in August 2026. One of
them, `notes/mobile-pwa-handoff.md`, is still the binding spec for the mobile shell and is cited by 17 live files,
and the credential-leak gate declares a `notes` surface that fails vacuously the moment the folder is gone. So the
folder cannot simply be deleted.

## What Changes

- Move `notes/mobile-pwa-handoff.md` to `docs/mobile-pwa-handoff.md` (a pure rename, content unchanged) and update
  every live citation of the old path (frontend comments, one frontend test comment, `frontend/app.html`,
  `frontend/pwa-assets.config.ts`, `e2e/README.md`, the HEL-450 device plan). Comment-only edits.
- Delete the other 7 files in `notes/` (none is cited by a live file).
- Credential gate: remove the `notes` surface (`notesRoot` and its `SURFACES` entry) and every `notes` mention in
  the gate's comments and failure message. `docs/` stays a declared surface, so the moved file stays scanned.
- Selftest: remove the `notes` plant path and its case-1 iteration; repoint the three general-behaviour cases that
  used the `notes` entry only as a vehicle (vacuous root, unrecognised check name, duplicate id) at the `docs`
  entry, so their coverage is kept. Drop `/notes/.hel846-plant.md` from `.gitignore`.
- `CLAUDE.md`: drop the pointer to `notes/orchestration-iron-laws-handoff.md` (minimal rewording).
- `CONTRIBUTING.md`: drop `notes/` from the credential-gate section's two sentences (no growth; the file is already
  over the length limit).
- `.dockerignore`: drop `notes/`.
- Archived openspec changes and `docs/superpowers/` stay as written.

## Capabilities

### New Capabilities

(none)

### Modified Capabilities

- `agent-surface-credential-gate`: the "Declared scan surfaces" requirement stops naming a notes tree among the
  delivery-evidence surfaces.

## Impact

- Files: `notes/**` (deleted/moved), `docs/mobile-pwa-handoff.md` (new path), `scripts/check-no-credential-in-agent-surface.mjs`,
  `scripts/check-no-credential-in-agent-surface/{constants,checks,run}.mjs`,
  `scripts/check-no-credential-in-agent-surface-selftest/{hel846-cases,harness,paths}.mjs`, `.gitignore`,
  `.dockerignore`, `CLAUDE.md`, `CONTRIBUTING.md`, `e2e/README.md`, `e2e/device-plans/hel450-android-chrome.devplan.ts`,
  `frontend/app.html`, `frontend/pwa-assets.config.ts`, 13 files under `frontend/src/` (comments only).
- No runtime behaviour change, no API, schema or migration change.
