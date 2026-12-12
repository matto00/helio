## Why

The Home shelf's icon preview draws an Output panel's block with the chart glyph whenever the panel list gives no
known `outputKind`. That covers removed Output panels (the panel list omits `outputKind` for them), unbound ones, and
kinds this build does not know. A removed panel therefore looks like a live chart, which is misleading (HEL-2082,
found while delivering HEL-2048).

## What Changes

- An Output panel's large block with no known kind (removed, unbound, or an unknown kind value) draws a neutral glyph
  instead of the chart glyph. The neutral glyph differs from all seven Output kind glyphs (and from every panel-type
  glyph) and is legible in light and dark themes.
- Live Output panels with a known kind keep their kind glyph; non-Output panels keep their panel-type glyph.
- The neutral glyph is classified in HEL-2080's per-axis wide-ink sets from its ink measured on the lucide-react
  version the worktree installs, so the glyph-fit rule keeps holding for it.
- Jest covers the removed (no `outputKind`) and unknown-kind cases; a Playwright spec shows the removed, unknown-kind
  and live cases in the running app.

## Capabilities

### New Capabilities

None.

### Modified Capabilities

- `home-page`: the Dashboard shelf requirement's icon preview uses a neutral glyph, not the chart glyph, for an Output
  panel whose kind is not known.

## Impact

- `frontend/src/features/home/ui/IconThumbnail.tsx` (glyph choice for an Output block with no known kind; wide-ink
  classification), `frontend/src/features/home/ui/IconThumbnail.test.tsx`.
- A new e2e spec under `e2e/`.
- No backend, schema, API or CSS change expected (the glyph-fit CSS from HEL-2080 already handles any classified
  glyph).
