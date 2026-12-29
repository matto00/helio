// HEL-2306: which cells of a reduced loop a run holds. Pull requests run `usual`. The nightly run (HELIO_E2E_SLOW=1,
// `--grep @nightly`) runs `wide` only: CI on `main` already ran the usual cells on the same files. A test or describe
// with such a loop carries the tag `@nightly`. See docs/nightly-browser-checks.md.
export const NIGHTLY = process.env.HELIO_E2E_SLOW === "1";

export const cells = <const T>(usual: readonly T[], wide: readonly T[]): readonly T[] =>
  NIGHTLY ? wide : usual;

/** The same for a loop that pull requests filter: the cells `onPr` picks there, the others nightly. */
export const cellsWhere = <T>(all: readonly T[], onPr: (cell: T) => boolean): T[] =>
  all.filter((cell) => onPr(cell) !== NIGHTLY);
