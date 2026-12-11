/** Keyboard steps of a pane handle: the arrow keys move the handle this many px (Shift: the large step). */
export const KEY_STEP = 16;
export const KEY_STEP_LARGE = 64;

/** Clamps `value` into `[min, max]`; when `max` is below `min` (a tiny window) the min wins. */
export function clampSize(value: number, min: number, max: number): number {
  return Math.max(min, Math.min(value, Math.max(min, max)));
}
