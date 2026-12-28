// Rule 2: one theme and one size. A loop over either that newly applies to a browser test needs a reason (design D7).
import { scanLoops } from "./loop-scan.mjs";

/** Base pairs by what they apply to, so each one excuses one head pair. */
function basePairs(files) {
  const known = new Map();
  for (const file of files) {
    for (const pair of scanLoops(file)) {
      const key = pair.subject.test ?? pair.subject.helper;
      if (!known.has(key)) known.set(key, []);
      known.get(key).push(pair);
    }
  }
  return known;
}

/** Old when the same header applied to the same subject and the list held every entry it holds now. */
function takeOld(candidates, pair) {
  const index = (candidates ?? []).findIndex(
    (old) =>
      old.header === pair.header &&
      pair.over.every((o) => old.over.includes(o)) &&
      [...pair.entries].every((entry) => old.entries.has(entry)),
  );
  if (index < 0) return false;
  candidates.splice(index, 1);
  return true;
}

export function checkLoops({ base, head }, { pairs }) {
  const browser = (files) => [...files.values()].filter((f) => f.kind === "browser" && f.source);
  const known = basePairs(browser(base));
  const failures = [];
  for (const file of browser(head)) {
    for (const pair of scanLoops(file)) {
      const { test, helper } = pair.subject;
      if (takeOld(known.get(test ? pairs.get(test) : helper), pair)) continue;
      const colour = pair.over.join() === "themes" && test?.tags.includes("@colour");
      if (pair.answered || colour) continue;
      const subject = test ? `test "${test.title}"` : `helper ${helper}`;
      failures.push({
        rule: "loop",
        file: file.path,
        line: pair.line,
        title: test?.title ?? helper,
        message:
          `${file.path}:${pair.line} new loop over ${pair.over.join(" and ")} (${pair.text}) applies to ${subject}. ` +
          `Run one theme and one size, or say why on that line or above it: // sweep: <at least three words>`,
      });
    }
  }
  return failures;
}
