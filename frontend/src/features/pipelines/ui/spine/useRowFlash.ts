// HEL-1631 (design.md D8): the changed-row flash of the preview grid, moved out of `StepPreviewTable`.

import { useMemo, useState } from "react";

import { toJsonRows } from "../../evaluator";
import type { Frame } from "../../evaluator";

/** At most this many evaluated rows are rendered; the count above shows the whole frame. */
const ROWS_SHOWN = 50;
/** A frame this much new is whole-table churn, not a change worth flashing. */
const FLASH_ROW_CAP = 200;
/** How many rows of a frame the flash compares (the cap counts new rows among these). */
const FLASH_SCAN_ROWS = 1000;

type JsonRow = Record<string, null | boolean | string | number>;

export const rowKey = (row: Record<string, unknown>): string => JSON.stringify(row);

interface FlashState {
  source: Frame | null;
  keys: ReadonlySet<string>;
  shown: JsonRow[];
  /** `rowKey`s of the rows new in this frame. */
  changed: ReadonlySet<string>;
}

const NO_FLASH: FlashState = { source: null, keys: new Set(), shown: [], changed: new Set() };

/**
 * The rows to draw for an evaluated `frame`, and which of them are new. Only a draft flashes: without one (HEL-2288: a billed
 * step shown from its sample) the rows are drawn plain. State, set while rendering when the frame object changes; the first
 * draft frame is compared with the saved pipeline's frame for the same step (`baseRows`).
 */
export function useRowFlash(
  draftActive: boolean,
  frame: Frame | null,
  baseRows: Frame | undefined,
): { shown: JsonRow[]; changed: ReadonlySet<string> } {
  const [flash, setFlash] = useState<FlashState>(NO_FLASH);
  if (draftActive && frame !== flash.source) {
    // The comparison scans the first FLASH_SCAN_ROWS rows (not just the ones shown), so the cap sees a real churn.
    const scanned = frame === null ? [] : toJsonRows(frame.slice(0, FLASH_SCAN_ROWS));
    const shown = scanned.slice(0, ROWS_SHOWN);
    const previousKeys =
      flash.source !== null
        ? flash.keys
        : new Set(toJsonRows((baseRows ?? []).slice(0, FLASH_SCAN_ROWS)).map(rowKey));
    const comparable = flash.source !== null || baseRows !== undefined;
    const scannedKeys = scanned.map(rowKey);
    const newCount = comparable ? scannedKeys.filter((k) => !previousKeys.has(k)).length : 0;
    const newKeys =
      comparable && newCount <= FLASH_ROW_CAP
        ? scannedKeys.slice(0, ROWS_SHOWN).filter((k) => !previousKeys.has(k))
        : [];
    setFlash({ source: frame, keys: new Set(scannedKeys), shown, changed: new Set(newKeys) });
  }
  const plain = useMemo(
    () => (draftActive || frame === null ? [] : toJsonRows(frame.slice(0, ROWS_SHOWN))),
    [draftActive, frame],
  );
  return draftActive ? flash : { shown: plain, changed: NO_FLASH.changed };
}
