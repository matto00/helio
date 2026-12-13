## Context

`.audit-event-table__id` (frontend/src/features/audit/ui/AuditEventTable.css) is a `display: block` span with
`white-space: nowrap; overflow: hidden; text-overflow: ellipsis`, a reserved `border-bottom: 1px solid transparent`
that turns `--app-border-strong` on `:hover` (inside `@media (hover: hover)`), and a `:focus` rule that un-clips and
wraps it (`white-space: normal; overflow: visible; overflow-wrap: anywhere`). A block box fills its containing block,
so its border is as wide as the cell, not the text.

## Goals / Non-Goals

**Goals:** the hover underline is only as wide as the visible text; ellipsis, `title`, focus-reveal and the HEL-866
contrast guard keep working at 390 and 1280 px in both themes; DESIGN.md and the HEL-2075 archive describe the state
as shipped.

**Non-Goals:** changing the hover colour, the focus ring, the column widths, or any other table cell.

## Decisions

1. **`width: fit-content; max-width: 100%` on the id span, keeping `display: block`.** `fit-content` makes the block
   shrink to its max-content width; `max-width: 100%` caps it at the cell so a long id still overflows its own box
   and gets the ellipsis. Keeping `display: block` keeps the id on its own line under the resource type and keeps
   `margin-top` behaviour. Alternative `display: inline-block; max-width: 100%` was rejected: inline-block sits on the
   line box and adds baseline/line-height gap below it (a hover-height shift risk the HEL-2075 guard asserts against),
   and it would need `vertical-align` tuning. Alternative `text-decoration: underline` was rejected: HEL-2075 chose a
   reserved border precisely so the HEL-866 guard reads a border-channel change, and text-decoration on an ellipsised
   span does not underline the ellipsis consistently across engines.
2. **On focus**, the span is already `white-space: normal`; with `fit-content` and `max-width: 100%` a long id wraps
   inside the cell width (`overflow-wrap: anywhere`), so focus-reveal is unchanged. No new focus rule.
3. **Guard.** Extend `e2e/hel2075-audit-table-stable-widths.spec.ts`, in BOTH the 1280 px test and the 390 px test
   (the ticket names both viewports), with one helper used by both:
   - **Non-truncated set** = the id spans whose `textContent.length === 36` (the ordinary UUIDs). Assert the set is
     non-empty first, then for each: the span's rendered width is within 1 px of its text's width (a `Range` over the
     text node, `getBoundingClientRect().width`). Message: "the id's hover underline is no wider than its text".
   - **Truncated case** = the span whose text is exactly `LONG_ID` (found by value, never by `scrollWidth`; it is on
     page 1 under the default sort at both viewports). Assert `scrollWidth > clientWidth` AND the span's width is
     within 1 px of its cell's content width (the `td`'s `clientWidth` minus its computed left and right padding).
     Message: "a long id is capped at its cell and keeps its ellipsis".
   - Red on the current CSS: the UUID spans are the full cell width, so the non-truncated assertion fails by the
     overshoot (at both viewports). Mutation: removing `max-width: 100%` must fail the NEW truncated-case assertion,
     quoted by its own message in the evidence (not only the pre-existing "ellipsised before focus" check).
   - **Re-base the existing 390 px headroom probe** ("a UUID fits with headroom", the `uuidSlack` block). It measures
     the span's `clientWidth` as a stand-in for the column; after the fix that is the text width, so it would drop to
     about 0. Re-base it onto the cell's content width (the `td`'s `clientWidth` minus its horizontal padding), same
     `>= 32` threshold, and show the re-based probe passing on the current CSS AND after the fix, so it is a
     re-measurement, not a weakened guard.
4. **Measurement.** The overshoot is measured in the running app before the fix (span width minus text width for a
   UUID at 1280 px) and recorded in the evidence; the ticket's "about 38 px" is a claim, not an input.
5. **Archive edit.** The note on the archived task 3.5 is an added sentence under the task line, not a change to its
   checkbox or wording; the OpenSpec hygiene pre-commit check must accept an edit inside `openspec/changes/archive/`
   (verified at commit; if refused, escalate rather than bypass).

## Risks / Trade-offs

- `fit-content` is supported by every engine the app targets (unprefixed in Chromium, Firefox 94+, Safari 11+); low
  risk.
- A narrower hover target: the span's hoverable area shrinks to the text. The row hover is unchanged, and the id is
  still a tab stop with its own focus ring, so this is the intended behaviour, not a regression.
