// HEL-2033 (design.md D2): the pure min/max math of the pipeline detail panes. All sizes are CSS pixels. A max below its
// min (a tiny window) means the min wins, so no pane is ever sized below its minimum.

import { clampSize } from "../../../../shared/ui/paneSeparatorMath";

export interface PaneRange {
  min: number;
  max: number;
}

export type PaneId = "spine" | "output" | "disclosureOutput" | "editor";

/** The centre column keeps at least this much width. */
export const CENTRE_MIN_WIDTH = 320;
export const SPINE_MIN = 180;
export const SPINE_MAX = 480;
export const OUTPUT_MIN = 280;
export const OUTPUT_MAX = 720;
export const DISCLOSURE_OUTPUT_MIN = 120;
/** The body's and the open Output section's 1px top borders, which sit between the centre column and the section's size. */
export const DISCLOSURE_CHROME = 2;
export const EDITOR_MIN = 96;
/** The preview keeps its title row (top border, header padding, one line: 37px measured) plus this much row space. */
export const PREVIEW_TITLE_ROW = 37;
export const PREVIEW_ROWS_MIN = 96;
export const PREVIEW_MIN = PREVIEW_TITLE_ROW + PREVIEW_ROWS_MIN;

export { clampSize };

function range(min: number, absoluteMax: number, room: number): PaneRange {
  return { min, max: Math.max(min, Math.min(absoluteMax, room)) };
}

/** The steps list; `outputWidth` is the Output track's applied width (0 in the narrow-desktop layout). */
export function spineRange(bodyWidth: number, outputWidth: number): PaneRange {
  return range(SPINE_MIN, SPINE_MAX, bodyWidth - outputWidth - CENTRE_MIN_WIDTH);
}

/** The Output column (three-column layout); `spineWidth` is the steps track's applied width. */
export function outputRange(bodyWidth: number, spineWidth: number): PaneRange {
  return range(OUTPUT_MIN, OUTPUT_MAX, bodyWidth - spineWidth - CENTRE_MIN_WIDTH);
}

/** The least height the centre column needs: the editor minimum, the preview minimum, the gap between them and its padding. */
export function centreColumnMin(gap: number, paddingY: number): number {
  return EDITOR_MIN + PREVIEW_MIN + gap + paddingY;
}

/** The opened Output section of the narrow-desktop layout (its height): the centre column keeps `centreMin` (see
 *  `centreColumnMin`), so no size of the section can squeeze the preview below its minimum. */
export function disclosureOutputRange(bodyHeight: number, centreMin: number): PaneRange {
  return range(
    DISCLOSURE_OUTPUT_MIN,
    Number.POSITIVE_INFINITY,
    bodyHeight - centreMin - DISCLOSURE_CHROME,
  );
}

/** The step editor (its height) above the preview, which keeps `previewMin` and the `gap` between them. */
export function editorRange(mainHeight: number, previewMin: number, gap: number): PaneRange {
  return range(EDITOR_MIN, Number.POSITIVE_INFINITY, mainHeight - previewMin - gap);
}

/** The ranges used before the page is laid out (jsdom, `display: none`): only the absolute caps apply. */
export const UNMEASURED_RANGES: Record<PaneId, PaneRange> = {
  spine: { min: SPINE_MIN, max: SPINE_MAX },
  output: { min: OUTPUT_MIN, max: OUTPUT_MAX },
  disclosureOutput: { min: DISCLOSURE_OUTPUT_MIN, max: 4000 },
  editor: { min: EDITOR_MIN, max: 4000 },
};
