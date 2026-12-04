import type { DataGridDensity, DataGridVariant } from "./dataGridTypes";

/** Minimum column width (px) enforced by the drag-resize gesture. */
export const MIN_COLUMN_WIDTH = 60;

/**
 * Default width (px) seeded onto any `"full"`-variant column that has
 * neither been resized nor given an explicit `ColumnDef.width` — required
 * once `table-layout: fixed` is engaged (see `DataGrid.css`): fixed layout
 * allocates column widths from the first row's declared widths only and
 * does not fall back to content measurement, so a column left without an
 * explicit width collapses toward ~0px as soon as any sibling column has
 * one (confirmed live in evaluation-1.md, cycle 1 — an untouched column
 * shrank to ~13px). Every `"full"`-variant column gets this fallback so
 * unresized columns render at a stable, reasonable width instead.
 */
export const DEFAULT_COLUMN_WIDTH = 160;

/** Width (px) nudged per arrow-key press while a resize handle is focused —
 * the keyboard-operable equivalent of the drag gesture (DESIGN.md §8). */
export const KEYBOARD_RESIZE_STEP = 10;

/**
 * HEL-451 design D10-12 (owner-ruled), CORRECTED AGAIN (skeptic-evaluator
 * cycle 4) — the height, measured against `.ui-data-grid__frame`'s OWN
 * `clientHeight` (not `.panel-content`'s and not the panel item's — both
 * include title-bar/footer/disclosure amounts that have nothing to do
 * with whether the CHROME ITSELF fits, exactly the confusion that
 * produced D10-3a's withdrawn "~200px against ~140px" arithmetic), below
 * which the ADDITIONAL filter chrome (quick-filter row, per-column filter
 * row) defaults to COLLAPSED rather than expanded, even when a persisted
 * filter is already active.
 *
 * **Cycle-3's 151px was wrong, and wrong in the D10-3a shape: not a
 * number slightly off, but the wrong term set summed.** It excluded the
 * filtered-empty message as "separately bounded" — true only of the
 * COMPACT message (44px, `line-clamp`-bounded). But when the app auto-
 * EXPANDS at ≥151px, the message ALSO reverts to its full, unclamped
 * form (86px measured live, evaluation-3.md) — so the real chrome the
 * app must hold in the filtered-empty state, right at its own threshold,
 * is `37 + 37 + 86 = 160px`, already more than 151px, before the grid
 * itself has ANY room. Reproduced live with no forced styles: a 167px
 * modal frame auto-expanded and crushed `.ui-data-grid` to 7px — header
 * row and every per-column filter input present in the DOM, invisible in
 * a 7px sliver.
 *
 * This threshold now governs the WORST state it must hold: the app
 * auto-expanding into a filtered-empty (full message) result, with the
 * grid still keeping a header row and one per-column filter input
 * usable. Both are load-bearing per D10-12; do not shrink this back to
 * "chrome only" or "message only" — this is the derivation D10-3a and
 * cycle-3's threshold both got wrong the same way.
 *
 * Derived from measured heights (evaluation-2.md + evaluation-3.md +
 * evaluation-4.md, live-measured, not guessed):
 * - toolbar: 37px (always rendered when `filterable`)
 * - quick-filter row: 37px (only when the additional rows are expanded)
 * - FULL (unclamped) filtered-empty message: 86px (evaluation-3.md,
 *   measured live) — the worst case the threshold must hold, since the
 *   compact 44px form only applies below this same threshold
 * - minimum usable grid height (one header row + one per-column filter
 *   input): **79.5px, measured live (evaluation-4.md)** — NOT the header
 *   row's own 34.5px doubled. That was a THIRD assumed threshold term in
 *   this ticket (after D10-3a's withdrawn arithmetic and cycle-3's
 *   143px), corrected by measurement rather than left as a plausible
 *   guess: the per-column filter row is NOT "the same recipe as the
 *   header row" height-wise — it carries `<input>` elements, and measures
 *   **45px**, not ~34.5px. Header (34.5) + per-column row (45) = 79.5px.
 *   This is ALSO the `GRID_MIN_USABLE_HEIGHT_PX` floor enforced in CSS
 *   below (D10-12's second, independent remedy)
 *
 * Honest expanded floor: 37 + 37 + 86 + 79.5 = 239.5px. Plus one
 * `--space-2` (8px) buffer for measurement/rounding slack, matching the
 * same methodology as the withdrawn 151px derivation = **247.5px**.
 *
 * **Accepted consequence (owner-ruled, not a regression, D10-12).** The
 * dashboard panel's grid-layout size steps mean this raised threshold
 * collapses filters by default at the enforced minimum AND the next step
 * up, expanding only at the third step. This is what auto-collapse is
 * for; it is not tuned away.
 *
 * **Why the grid still needs its OWN CSS floor (D10-12's second remedy,
 * NOT redundant with this constant).** This threshold only governs what
 * the APP chooses to auto-expand into. D10-11 explicitly sanctions a
 * USER overriding the collapsed default by clicking the toggle, even in
 * a panel shorter than 247.5px — and without a floor on `.ui-data-grid`
 * itself, that one click reproduces the identical crushed-grid state,
 * just chosen by the user instead of the app. The threshold makes the
 * broken state UNCHOSEN by the app; the CSS floor (`GRID_MIN_USABLE
 * _HEIGHT_PX`, `.ui-data-grid--full`'s `min-height` in DataGrid.css)
 * makes it UNREACHABLE at all. When the floor pushes chrome past the
 * frame's available height, `.panel-content--table` scrolls — accepted
 * ONLY on this user-override path (D10-11: "a user who expands filters
 * in a short panel gets the expanded chrome and whatever scrolling
 * follows"); the no-scroll invariant still holds in every state the APP
 * itself chooses, which is exactly what this constant protects.
 *
 * **What the test suite does and does not cover for these two constants
 * (skeptic final-gate note, made explicit here rather than left implicit
 * in a gate report).** `DataGrid.test.tsx`'s guards are real and DO catch
 * an INCOHERENT edit — e.g. lowering this threshold alone, or the CSS
 * floor alone, back toward 151/69 while the other stays at its corrected
 * value: the arithmetic guard and the CSS-floor guard both go red. They
 * do NOT catch a COHERENT wrong pair: cycle 4 shipped `69` /
 * `237` — a self-consistent but INSUFFICIENT combination (the CSS in
 * sync with the threshold's own stated derivation, both simply computed
 * from an unmeasured term) — and the ENTIRE suite stayed green against
 * it, because jsdom cannot compute real layout and every guard here
 * checks internal consistency between the constants and the CSS, not
 * whether either is geometrically sufficient. Only a LIVE sweep (a real
 * browser, the actual boundary, both surfaces) can confirm sufficiency.
 * Changing either constant requires that live sweep — a green test run
 * proves the change is internally consistent, never that it is correct.
 */
export const FRAME_FILTER_COLLAPSE_THRESHOLD_PX = 247.5;

/**
 * HEL-451 design D10-12, CORRECTED (skeptic-evaluator cycle 5) — the
 * `min-height` floor `.ui-data-grid--full` carries in DataGrid.css,
 * exported (not read by any OTHER JS at runtime, only by tests) so the
 * two halves of the same measured derivation stay next to each other
 * rather than drifting apart the way `FRAME_FILTER_COLLAPSE_THRESHOLD_PX`'s
 * cycle-3 comment and `filteredEmptyCompact`'s comment already drifted
 * once. One header row (34.5px, D10-7) plus one per-column filter row —
 * **45px, measured live (evaluation-4.md), NOT the header row's own
 * height reused: the per-column row carries `<input>` elements and is
 * genuinely taller.** 34.5 + 45 = 79.5px. Keep this value and
 * DataGrid.css's literal in sync if either measurement changes —
 * `DataGrid.test.tsx` asserts they match syntactically, which is NOT the
 * same as asserting they are geometrically sufficient (see
 * `FRAME_FILTER_COLLAPSE_THRESHOLD_PX`'s own doc comment above for the
 * full statement of that limitation — it applies equally to this
 * constant's own literal).
 *
 * This floor is UNCONDITIONAL — it applies to `.ui-data-grid--full`
 * regardless of the toggle's collapsed/expanded state, not only while
 * expanded. That is why the filtered-empty COLLAPSED floor
 * (`filteredEmptyCompact`'s own doc comment, below) must include this
 * floor's full 79.5px, not just the header row's 34.5px — a mistake this
 * ticket's own `files-modified.md` made once before being corrected.
 */
export const GRID_MIN_USABLE_HEIGHT_PX = 79.5;

/**
 * HEL-458 design D4 — number of rows at or below which the `full` variant
 * renders every row normally with zero windowing engaged. Same order of
 * magnitude as `deriveColumns`'s "first 50 rows" column-sampling heuristic
 * but independently tunable (a different concern: sampling cost vs.
 * rendering cost). Exported so a live-measured revision has one place to
 * change, and so `DataGrid.test.tsx` can size fixtures unambiguously above
 * or below the boundary — a test whose row count sits below the threshold
 * would pass regardless of whether windowing works at all (HEL-1060).
 */
export const VIRTUALIZATION_ROW_THRESHOLD = 150;

/**
 * HEL-458 design D3 — provisional per-density row-height ESTIMATE used only
 * for the pre-measurement render's bounded initial window (never the value
 * windowing math runs on once a real row has been measured). Seeded from
 * each density's own padding/font-size tokens (DataGrid.css): vertical
 * padding (top+bottom) + an approximate line-height for that density's
 * font-size + the 1px `border-bottom` every body cell carries.
 * - `condensed`: 2×`--space-1` (8px) + ~18px line-height (`--text-xs`) + 1px
 * - `normal`: 2×`--space-2` (16px) + ~21px line-height (`--text-sm`) + 1px
 * - `spacious`: 2×`--space-3` (24px) + ~24px line-height (`--text-base`) + 1px
 * The `useLayoutEffect` below corrects this to the real measured value from
 * the first mounted body row before paint (mirrors the existing
 * `headerRowRef` measurement pattern) — this estimate only governs how many
 * rows the very first render mounts.
 */
export const ROW_HEIGHT_ESTIMATE_PX: Record<DataGridDensity, number> = {
  condensed: 27,
  normal: 38,
  spacious: 49,
};

export const DEFAULT_DENSITY: Record<DataGridVariant, DataGridDensity> = {
  preview: "condensed",
  full: "normal",
};
