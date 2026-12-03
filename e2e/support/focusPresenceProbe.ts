// HEL-1946: split by topic into ./focusPresenceProbe/*.ts (code moved verbatim, `export` added only where another module
// needs a name); this file stays the import surface with the original export list. The module comment explaining the
// probe now opens ./focusPresenceProbe/types.ts.
export {
  type RawIndicator,
  type ElementRect,
  type IndicatorSnapshot,
} from "./focusPresenceProbe/types";
export {
  readIndicatorSnapshot,
  parseHaloSpread,
  parseHaloColor,
  type AncestorBox,
  readAncestorClipBoxes,
} from "./focusPresenceProbe/readers";
export { type Backdrop, readBackdrop } from "./focusPresenceProbe/backdrop";
export { type Verdict, type Finding, measureOneElement } from "./focusPresenceProbe/measure";
