// How alike two test bodies are: the lines they share (design D4, the last matching round).

/** Trimmed lines that hold a letter or digit: blank lines, lone brackets and comment lines say nothing about a test. */
export const significantLines = (source) =>
  source
    .split("\n")
    .map((line) => line.trim())
    .filter((line) => /[A-Za-z0-9]/.test(line) && !/^(\/\/|\/\*|\*)/.test(line));

/**
 * A test retitled and edited in place: nearly all lines are shared, or nearly all of the old ones are kept and half
 * are shared (the test was extended), or half are shared under nearly the same title.
 */
const NEARLY_ALL_LINES = 0.85;
const HALF_THE_LINES = 0.5;
const SAME_TITLE_WORDS = 0.8;
/** A body this short shares lines by chance, so it always needs the title as well. */
const SHORT = 3;

/** How many items of `a` are in `b`, each item counted once per time it occurs. */
function inCommon(a, b) {
  const left = [...b];
  let common = 0;
  for (const item of a) {
    const at = left.indexOf(item);
    if (at < 0) continue;
    left.splice(at, 1);
    common++;
  }
  return common;
}

/** Twice the items in common over the items of both lists. */
const share = (a, b) =>
  a.length + b.length === 0 ? 0 : (2 * inCommon(a, b)) / (a.length + b.length);

const words = (title) =>
  title
    .toLowerCase()
    .split(/[^a-z0-9]+/)
    .filter(Boolean);

/**
 * `{ lines, kept, title }` when `before` and `after` are clearly one test, edited, else null. `lines` and `title` are
 * the shares of both versions; `kept` is the share of the old lines that are still there.
 */
export function editedFrom(before, after) {
  if (before.body === null || after.body === null) return null;
  const lines = share(before.lines, after.lines);
  const kept = before.lines.length ? inCommon(before.lines, after.lines) / before.lines.length : 0;
  const title = share(words(before.title), words(after.title));
  const short = Math.min(before.lines.length, after.lines.length) <= SHORT;
  // Extended: without the second limit a small removed test would vanish into any big new one that holds its lines.
  const extended = kept >= NEARLY_ALL_LINES && lines >= HALF_THE_LINES;
  const alike =
    (!short && (lines >= NEARLY_ALL_LINES || extended)) ||
    (lines >= HALF_THE_LINES && title >= SAME_TITLE_WORDS);
  return alike ? { lines, kept, title } : null;
}
