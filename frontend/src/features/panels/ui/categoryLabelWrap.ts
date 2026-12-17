// HEL-1566 -- wraps a bar chart's category label into at most `maxLines` lines of `perLine` characters. Split out of
// barCategoryLabels.ts, which decides the line limit; this decides where each line breaks.

export const ELLIPSIS = "…";
/** The mark at the end of a line where a word is split. It counts toward the line limit. */
const HYPHEN = "-";
/** A split word keeps at least this many letters before the hyphen ... */
const MIN_HEAD_LETTERS = 2;
/** ... and at least this many on the next line, so a single stray letter is never left alone. */
const MIN_TAIL_LETTERS = 3;

// Hangul jamo, CJK radicals to Yi, Hangul syllables, CJK compatibility ideographs, vertical and small forms, full-width
// forms. Built from a string of escapes: literal characters here were once normalized into an overlapping range.
const WIDE_CHAR = new RegExp(
  "[\\u1100-\\u115F\\u2E80-\\uA4CF\\uAC00-\\uD7A3\\uF900-\\uFAFF\\uFE30-\\uFE6F\\uFF00-\\uFF60\\uFFE0-\\uFFE6]",
  "u",
);
const LETTER = /^\p{L}$/u;
/** A full-width (CJK) character is drawn two characters wide. */
export const charWidth = (ch: string): number => (WIDE_CHAR.test(ch) ? 2 : 1);
export const widthOf = (text: string): number =>
  [...text].reduce((sum, ch) => sum + charWidth(ch), 0);

function takeWidth(text: string, limit: number): [string, string] {
  let used = 0;
  let index = 0;
  const chars = [...text];
  while (index < chars.length && used + charWidth(chars[index]) <= limit) {
    used += charWidth(chars[index]);
    index += 1;
  }
  return [chars.slice(0, index).join(""), chars.slice(index).join("")];
}

/** Words with the break that ends them: after a space, or after `-`, `_`, `/` that follows a word character. */
export function segments(text: string): string[] {
  const out: string[] = [];
  let current = "";
  const chars = [...text];
  chars.forEach((ch, i) => {
    current += ch;
    const prev = chars[i - 1];
    const next = chars[i + 1];
    const joiner =
      "-_/".includes(ch) && prev !== undefined && prev !== " " && !"-_/ ".includes(prev);
    if (ch === " " || (joiner && next !== undefined && next !== " ")) {
      out.push(current);
      current = "";
    }
  });
  if (current) out.push(current);
  return out;
}

function ellipsize(text: string, perLine: number): string {
  const trimmed = text.trim();
  if (widthOf(trimmed) <= perLine) return trimmed;
  return takeWidth(trimmed, perLine - 1)[0].trimEnd() + ELLIPSIS;
}

/** The characters kept on a line before a hyphen, or null when no break of this word may carry one. A break needs a
 *  letter on both sides (a run of digits would read as part of the number, and CJK text breaks without a mark), leaves
 *  `MIN_HEAD_LETTERS` before the hyphen and `MIN_TAIL_LETTERS` after it, and the hyphen is part of the line limit. */
function hyphenBreak(chars: string[], perLine: number): number | null {
  for (
    let head = Math.min(perLine - HYPHEN.length, chars.length - MIN_TAIL_LETTERS);
    head >= MIN_HEAD_LETTERS;
    head--
  ) {
    if (LETTER.test(chars[head - 1]) && LETTER.test(chars[head])) return head;
  }
  return null;
}

/** The lines a word wider than a line is split into, and whether each ends in a hyphen; null when it cannot be split
 *  with the marks above. A word with a full-width character is split at the limit as it always was, with no hyphen. */
function splitWord(
  word: string,
  perLine: number,
): { lines: string[]; hyphenated: boolean[] } | null {
  const lines: string[] = [];
  const hyphenated: boolean[] = [];
  let rest = word;
  if ([...word].some((ch) => charWidth(ch) === 2)) {
    while (widthOf(rest) > perLine) {
      const [head, tail] = takeWidth(rest, perLine);
      lines.push(head);
      hyphenated.push(false);
      rest = tail;
    }
  } else {
    for (let chars = [...rest]; chars.length > perLine; chars = [...rest]) {
      const head = hyphenBreak(chars, perLine);
      if (head === null) return null;
      lines.push(chars.slice(0, head).join("") + HYPHEN);
      hyphenated.push(true);
      rest = chars.slice(head).join("");
    }
  }
  lines.push(rest);
  hyphenated.push(false);
  return { lines, hyphenated };
}

/** The label text for a line limit: greedy wrap at the break points into at most `maxLines` lines. A word longer than
 *  a line is split with a hyphen (letters only; at least 3 letters go on); whatever does not fit ends in an ellipsis,
 *  and so does a word that cannot be split that way (digits). One line is cut, never wrapped. */
export function wrapCategoryLabel(label: string, perLine: number, maxLines: number): string {
  // No room for even one character: nothing to fit (and the splitting below could not make progress).
  if (!(perLine >= 2)) return label;
  if (maxLines === 1) return ellipsize(label, perLine);
  const lines: string[] = [];
  const hyphenated: boolean[] = [];
  let current = "";
  for (const segment of segments(label)) {
    if (widthOf((current + segment).trimEnd()) <= perLine) {
      current += segment;
      continue;
    }
    if (current) {
      lines.push(current);
      hyphenated.push(false);
    }
    current = "";
    const word = segment.trimEnd();
    if (widthOf(word) <= perLine) {
      current = segment;
      continue;
    }
    const split = splitWord(word, perLine);
    if (!split) {
      // The word cannot be split with a hyphen: it takes one line, cut with an ellipsis.
      lines.push(ellipsize(word, perLine));
      hyphenated.push(false);
      continue;
    }
    lines.push(...split.lines.slice(0, -1));
    hyphenated.push(...split.hyphenated.slice(0, -1));
    current = split.lines[split.lines.length - 1] + segment.slice(word.length);
  }
  if (current) {
    lines.push(current);
    hyphenated.push(false);
  }
  if (lines.length <= maxLines) return lines.map((l) => l.trim()).join("\n");
  const kept = lines.slice(0, maxLines - 1).map((l) => l.trim());
  // The cut line is the rest of the label as written: the hyphens of the lines it swallows are not part of it.
  const rest = lines
    .slice(maxLines - 1)
    .map((l, i) => (hyphenated[maxLines - 1 + i] ? l.slice(0, -HYPHEN.length) : l))
    .join("");
  return [...kept, ellipsize(rest, perLine)].join("\n");
}
