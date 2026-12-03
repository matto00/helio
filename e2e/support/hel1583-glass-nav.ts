// HEL-1946: split by topic into ./hel1583-glass-nav/*.ts (code moved verbatim, `export` added only where another module
// needs a name); this file stays the import surface with the original export list. `describeGlassNav` registers the
// same tests under the same describe, now composed from three test-group functions.
export {
  AUTH,
  CSRF,
  THEMES,
  NAV,
  setTheme,
  openAt,
  settleNav,
  type Box,
  navGeometry,
} from "./hel1583-glass-nav/basics";
export {
  type Rgb,
  type Grab,
  grabNav,
  px,
  lum,
  contrast,
  mean,
  inkContrast,
  ringContrast,
  BACKDROPS,
  type Backdrop,
  setBackdrop,
  type ContrastRow,
  FLOORS,
} from "./hel1583-glass-nav/contrast";
export { describeGlassNav } from "./hel1583-glass-nav/describe";
