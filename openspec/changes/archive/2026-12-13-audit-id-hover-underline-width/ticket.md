# HEL-2100: Audit table id: hover underline runs past the text; document it in DESIGN.md

## Description

Found while delivering HEL-2075.

In the Settings audit table, a resource id shows a hairline underline on hover. The underline spans the whole column, so for a UUID it runs about 38 px past the end of the text.

## Acceptance Criteria

- The underline is only as wide as the visible text, for example `width: fit-content; max-width: 100%`.
- The ellipsis on a long id and the full value shown on focus still work. Check at 390 and 1280 px in both themes against the running app.
- The DESIGN.md truncated-value note describes the hover underline.
- The HEL-2075 archive's task 3.5 still describes a background wash that was dropped (task 3.6 replaced it). Add a note there saying so.

## Links

- Linear: https://linear.app/helioapp/issue/HEL-2100
- Related: HEL-2075 (openspec/changes/archive/2026-12-11-audit-table-stable-widths/)
