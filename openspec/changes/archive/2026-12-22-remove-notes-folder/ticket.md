# HEL-2231: Remove notes/: move the mobile PWA spec to docs/ and drop the notes surface from the credential gate

## Description

The owner asked (2026-12-22) to stop tracking `notes/`, which holds 8 historical docs last changed in August 2026.

Removing it is not a plain delete:

* `notes/mobile-pwa-handoff.md` is still the binding spec for the mobile shell. About 17 files cite it: frontend comments, `e2e/README.md` and the HEL-450 device plan. Move it to `docs/` and update every citation. Archived openspec changes and `docs/superpowers/` history can stay as written.
* The credential-leak gate (`scripts/check-no-credential-in-agent-surface.mjs`) has a `notes` surface that fails by design when its folder is missing, and its selftest (`scripts/check-no-credential-in-agent-surface-selftest/hel846-cases.mjs`) covers that surface. Remove the surface and its selftest cases. `docs/` stays scanned, so the moved file is still covered.
* Update the mentions in `CLAUDE.md` (the "historical" iron-laws handoff pointer) and `CONTRIBUTING.md` (the credential-gate section), and drop `notes/` from `.dockerignore`.
* Delete the other 7 files.

## Acceptance Criteria

**Done when:** `notes/` is gone, no live file cites a `notes/` path, and the credential gate and its selftest pass, with a mutation showing the `docs/` surface still catches a planted key.

## Context

- Priority: Medium. Project: Helio — Platform Readiness. Related: HEL-450.
- Driver brief: `.concertino/scratch/driver/prompts/p2231.txt` (main checkout). Driver rulings 2026-12-22: edit only CONTRIBUTING.md's credential-gate lines (HEL-2216 lane also edits CONTRIBUTING.md, a different hunk); App.mobile.css:156 is in scope; `.gitignore:98` goes with the removed selftest cases; `ProposalReview.test.tsx:190` and `scripts/release/backfill-tags.sh` are unrelated strings; the three general-behaviour hel846 cases are repointed at the docs surface, not deleted, and each shown to still fail when its behaviour is broken.
