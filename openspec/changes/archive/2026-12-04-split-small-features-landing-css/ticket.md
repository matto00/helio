# HEL-1969: Wave 3e: split the small feature folders and landing CSS over 400 lines

## Description

Sub-wave 3e of HEL-1947 (wave 3 of the file-length cleanup backlog: split frontend files over ~400 lines; owner ruling
2026-12-02: five sub-waves, one PR each). The file-length cleanup EPIC's id (the HEL number HEL-1947's own title
starts with) is never written anywhere in this change, the PR, the branch, commits or Linear comments (Linear closes a
referenced issue on merge and closing the epic cascade-closes every open wave). HEL-1947 itself may be named. The PR
says "Closes HEL-1947" only when the close-out check (design D8) finds no tracked frontend source file over ~400
lines; otherwise "Part of HEL-1947", naming each remaining file and why.

Split every tracked file over the ~400-line limit in the nine smaller `frontend/src/features/` folders and the landing
CSS (12 files, 7,625 lines at 64a64faed), with no behaviour or visual change. The parent wave's acceptance criteria and
evidence list apply.

Excluded (driver ruling): the 12 binary JPEGs in `landing/shots/`. `wc -l` counts them, but they are not source.

**Also lands here (owner ruling 2026-12-03, from HEL-1966).** The PipelineDetailPage test parts depend on state that
leaks across describe blocks: a `stubDialogMethods` `beforeAll` and leaked `analyzePipeline` mock defaults. Make each
describe set up its own state. This is test-only, with no production change. Every test title is kept, and each part
must pass when run on its own.

## Acceptance criteria (parent wave, applied to this sub-wave)

- Re-measure at start. Record the before and after line counts in the PR.
- Split each file into cohesive units such as components, hooks, selectors and utilities, with no behaviour or visual
  change. Public exports stay importable from their current paths, or every importer is updated in the same PR.
- Typecheck, lint (zero warnings), Prettier and the full frontend jest suite stay green, with the same number of tests
  or more. Test titles are kept. A visual spot-check in both themes covers the most-changed screens.
- PipelineDetailPage test parts: every describe sets up its own state; each part passes alone and in reverse/random
  order; titles kept; no production change.
- Close-out: list every tracked file under `frontend/` over ~400 lines (excluding generated snapshots, JSON fixtures,
  binaries) and state whether the parent wave can close.

## Driver brief

`driver-brief.md` in this directory binds every sub-agent.
