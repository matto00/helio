// One run of the check: the change, the settings, the changed test files, the four rules.
import { collectFiles } from "./collect.mjs";
import { Unreadable } from "./git.mjs";
import { kindOf } from "./kinds.mjs";
import { matchTests } from "./matching.mjs";
import { checkLabels } from "./rule-labels.mjs";
import { checkLoops } from "./rule-loops.mjs";
import { checkNames } from "./rule-names.mjs";
import { checkRemovals } from "./rule-removals.mjs";
import { checkSuites } from "./rule-suites.mjs";
import { readSettings } from "./settings.mjs";
import { selectTrees } from "./trees.mjs";

/**
 * `{ mode, baseSha, headName, compared, failures, notes }`. `env` is what git and the mode selection see; `base` and
 * `head` compare two commits by hand.
 */
export function runCheck({ cwd, env, base, head }) {
  const result = {
    mode: "unknown",
    baseSha: null,
    headName: null,
    compared: 0,
    failures: [],
    notes: [],
  };
  const ctx = { cwd, env };
  try {
    const trees = selectTrees(ctx, { base, head });
    Object.assign(result, { mode: trees.mode, baseSha: trees.baseSha, headName: trees.headName });
    const { labels } = readSettings(ctx, trees);
    const files = collectFiles(trees);
    result.compared = files.changes.length;
    const matched = matchTests(files);
    const removals = checkRemovals(trees, files.head, matched);
    result.failures.push(
      ...checkLabels(matched, labels),
      ...checkSuites(files, labels),
      ...checkNames(trees.changes),
      ...checkLoops(files, matched),
      ...removals.failures,
    );
    result.notes.push(...files.notes, ...matched.notes, ...removals.notes);
    if (trees.changes.length === 0) result.notes.push("no file differs between base and head");
    const unread = trees.notStaged().filter((path) => kindOf(path));
    if (unread.length > 0) result.notes.push(`not staged, so not read: ${unread.join(", ")}`);
  } catch (error) {
    if (!(error instanceof Unreadable)) throw error;
    result.failures.push({ rule: error.rule, message: error.message });
  }
  return result;
}
