// HEL-1946: split by topic into ./hel1582Phone/*.ts (code moved verbatim, `export` added only where another module
// needs a name); this file stays the import surface with the original export list. `registerSweeps` registers the same
// tests under the same `test.use` and describe, with the two test bodies moved to ./hel1582Phone/c8.ts and maximal.ts.
export { CSRF, AUTH, THEMES, SIZES, seedPipeline, openPipeline } from "./hel1582Phone/seed";
export { sheet, navTop, type Rect, rectOf, assertFits, sweepFloor } from "./hel1582Phone/floor";
export { registerHeavySweeps, registerC8Sweep, registerMaximalSweep } from "./hel1582Phone/sweeps";
