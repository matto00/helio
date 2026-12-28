// How alike two test bodies are: the lines they share (design D4, the last matching round).

/** Trimmed lines that hold a letter or digit: blank lines, lone brackets and comment lines say nothing about a test. */
export const significantLines = (source) =>
  source
    .split("\n")
    .map((line) => line.trim())
    .filter((line) => /[A-Za-z0-9]/.test(line) && !/^(\/\/|\/\*|\*)/.test(line));

/** A test retitled and edited in place: nearly all of its lines are kept, or half of them under nearly the same title. */
const NEARLY_ALL_LINES = 0.85;
const HALF_THE_LINES = 0.5;
const SAME_TITLE_WORDS = 0.8;
/** A body this short shares lines by chance, so it always needs the title as well. */
const SHORT = 3;

/** Twice the items in common over the items of both lists, each item counted once per time it occurs. */
function share(a, b) {
  const left = [...b];
  let common = 0;
  for (const item of a) {
    const at = left.indexOf(item);
    if (at < 0) continue;
    left.splice(at, 1);
    common++;
  }
  return a.length + b.length === 0 ? 0 : (2 * common) / (a.length + b.length);
}

const words = (title) =>
  title
    .toLowerCase()
    .split(/[^a-z0-9]+/)
    .filter(Boolean);

/** `{ lines, title }` shares when `before` and `after` are clearly one test, edited, else null. */
export function editedFrom(before, after) {
  if (before.body === null || after.body === null) return null;
  const lines = share(before.lines, after.lines);
  const title = share(words(before.title), words(after.title));
  const short = Math.min(before.lines.length, after.lines.length) <= SHORT;
  const alike =
    (!short && lines >= NEARLY_ALL_LINES) || (lines >= HALF_THE_LINES && title >= SAME_TITLE_WORDS);
  return alike ? { lines, title } : null;
}
