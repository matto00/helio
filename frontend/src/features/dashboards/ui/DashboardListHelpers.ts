/** Escapes `"` and `\` for safe embedding inside a double-quoted CSS attribute-selector value
 *  (`[aria-label="..."]`) -- e.g. `escapeAttributeSelectorValue('Say "hi"')` -- unlike
 *  `CSS.escape`, which escapes bare identifier characters (spaces included) and is the wrong tool
 *  for a value that's already inside quotes. Used only by the Share action's
 *  `restoreFocusSelector` (evaluation-2.md CR-E). */
export function escapeAttributeSelectorValue(value: string): string {
  return value.replace(/\\/g, "\\\\").replace(/"/g, '\\"');
}
