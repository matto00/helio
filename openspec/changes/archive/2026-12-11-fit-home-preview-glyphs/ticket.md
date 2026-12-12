# HEL-2080: Home preview glyphs spill past thin story blocks at 390 px

## Description

Found while delivering HEL-2048 (Output kind glyphs in Home previews). The sizing that causes it comes from HEL-2030.

At 390 px, the 16 px glyphs in the Home dashboard preview spill outside the thin story blocks they sit in.

## Acceptance criteria

* At 390 px, every glyph stays inside its block. It either scales to fit or is hidden when the block is too small, and
  design.md explains which.
* Desktop sizes are unchanged.
* Prove it in the running app in both themes at 390 and 1280 px, red-first.

## Driver notes (claims to verify)

* Owner ruling 2026-12-11: part of the polish batch.
* Reproduce in the running app first at 390 px, both themes, on a dashboard whose stories make thin blocks; capture which
  blocks spill and by how much (red evidence).
* Desktop: capture 1280 px before and after and compare.
* A Playwright guard, if added, must be shown failing on the old CSS; jest/RTL cannot measure layout.
* HEL-2082 (neutral glyph for removed/unknown-kind panels) touches the same code and is queued after this: sizing only.
