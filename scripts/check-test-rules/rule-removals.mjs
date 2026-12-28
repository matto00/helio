// Rule 6: a removed test names the test that still catches the fault, or says which behaviour is gone (design D8).
import { readHeadFile, WHOLE_FILE } from "./collect.mjs";
import { kindOf } from "./kinds.mjs";

const LIST = /^openspec\/changes\/(.*\/)?removed-tests\.json$/;
const FAULT_HINT = "what was broken on purpose, and where the red run is";
const NOTE_KEY = "behaviour removed";
const NOTE_HINT = "which feature was deleted or which change was reverted";
/** Spaces, control and format characters, and the other code points that show nothing (U+2800 is the blank braille). */
const UNSEEN = /[\s\p{C}\p{Default_Ignorable_Code_Point}\u2800]/gu;
const isBlank = (text) => text.replace(UNSEEN, "") === "";
const SHAPES =
  `{ "removed": [{file, title}], "survivor": {file, title}, "fault": "..." } or ` +
  `{ "removed": [{file, title}], "${NOTE_KEY}": "<what>" }, not both`;

const isName = (value) =>
  typeof value?.file === "string" &&
  typeof value?.title === "string" &&
  Object.keys(value).length === 2;

const isRemovedList = (removed) =>
  Array.isArray(removed) && removed.length > 0 && removed.every(isName);

const keyCount = (value) => Object.keys(value ?? {}).length;

/** One reader per kind of entry. */
function survivorEntry(value) {
  const { removed, survivor, fault } = value ?? {};
  const shaped =
    keyCount(value) === 3 &&
    isRemovedList(removed) &&
    isName(survivor) &&
    typeof fault === "string";
  return shaped ? { removed, survivor, fault: fault.trim() } : null;
}

/** The text is kept on one line, so it can't pose as another line of the check's output. */
function noteEntry(value) {
  const { removed, [NOTE_KEY]: what } = value ?? {};
  const shaped = keyCount(value) === 2 && isRemovedList(removed) && typeof what === "string";
  return shaped ? { removed, what: what.replace(/\s+/g, " ").trim() } : null;
}

function readEntries(trees, failures) {
  const paths = trees.changes.map((c) => c.headPath).filter((p) => p && LIST.test(p));
  const texts = trees.readHead(paths);
  const bad = (path, why) =>
    failures.push({ rule: "removal", file: path, message: `${path}: ${why}` });
  const entries = [];
  for (const path of paths) {
    let list;
    try {
      list = JSON.parse(texts.get(path));
    } catch (error) {
      bad(path, `not JSON: ${error.message}`);
      continue;
    }
    if (!Array.isArray(list)) {
      bad(path, "must be a list of entries");
      continue;
    }
    for (const value of list) {
      const entry = survivorEntry(value) ?? noteEntry(value);
      if (entry) entries.push({ ...entry, path });
      else bad(path, `an entry must be exactly ${SHAPES}`);
    }
  }
  return entries;
}

/** Why the survivor can't stand in, or null. It is judged by what exists at head. */
function survivorProblem(trees, head, { survivor, fault }) {
  if (isBlank(fault) || fault === FAULT_HINT) return `"fault" must say ${FAULT_HINT}`;
  const { file, title } = survivor;
  let read = head.get(file);
  if (!read && kindOf(file) && trees.headExists(file))
    read = readHeadFile(file, trees.readHead([file]).get(file));
  const found = read?.tests.filter((t) => t.title === title && t.title !== WHOLE_FILE) ?? [];
  if (found.some((t) => !t.skipped)) return null;
  if (found.length > 0)
    return `the survivor "${title}" in ${file} is skipped, so it catches nothing`;
  return `the survivor "${title}" in ${file} is not a test that exists after this change`;
}

/** Why the note can't be accepted, or null. Whether it is true is for the reviewers. */
const noteProblem = ({ what }) =>
  isBlank(what) || what === NOTE_HINT || what === "<what>"
    ? `"${NOTE_KEY}" must say ${NOTE_HINT}`
    : null;

function help(missing) {
  const names = missing.map(
    ({ file, test }) =>
      `{ "file": ${JSON.stringify(file.path)}, "title": ${JSON.stringify(test.title)} }`,
  );
  const removed = `[{ "removed": [${names.join(", ")}],\n`;
  return (
    `Name the test that still catches the fault. Add to openspec/changes/<name>/removed-tests.json\n` +
    `(a PR without an OpenSpec change uses openspec/changes/archive/<date>-<name>/removed-tests.json):\n` +
    removed +
    `   "survivor": { "file": "<file>", "title": "<title>" },\n` +
    `   "fault": "${FAULT_HINT}" }]\n` +
    `Or, only when a feature was deleted or a change reverted, so no test can survive:\n` +
    removed +
    `   "${NOTE_KEY}": "${NOTE_HINT}" }]\n` +
    `Reviewers check that the note is true. Tests for sign-in, permissions, row-level security, secrets, billing and ` +
    `data loss need the owner's yes, with either answer.`
  );
}

export function checkRemovals(trees, head, { removed }) {
  const failures = [];
  const notes = [];
  const covered = new Set();
  const names = (entry, { file, test }) =>
    entry.removed.some((r) => r.file === file.path && r.title === test.title);
  for (const entry of readEntries(trees, failures)) {
    const matched = removed.filter((r) => names(entry, r));
    const kept = entry.removed.filter(
      (r) => !matched.some((m) => m.file.path === r.file && m.test.title === r.title),
    );
    for (const r of kept)
      notes.push(`${entry.path}: "${r.title}" in ${r.file} is not removed by this change`);
    if (matched.length === 0) continue;
    const isNote = entry.what !== undefined;
    const problem = isNote ? noteProblem(entry) : survivorProblem(trees, head, entry);
    if (problem) {
      const list = matched.map((m) => `"${m.test.title}"`).join(", ");
      failures.push({
        rule: "removal",
        file: entry.path,
        message: `${entry.path}, entry for ${list}: ${problem}`,
      });
    } else if (isNote) {
      for (const { file, test } of matched) {
        notes.push(
          `behaviour removed (check that it is true): "${test.title}" in ${file.path}: ${entry.what} [${entry.path}]`,
        );
      }
    }
    for (const m of matched) covered.add(m);
  }
  const missing = removed.filter((r) => !covered.has(r));
  for (const { file, test } of missing) {
    failures.push({
      rule: "removal",
      file: file.path,
      line: test.line,
      title: test.title,
      message: `${file.path}:${test.line} removed test "${test.title}" has no survivor and no note`,
    });
  }
  if (missing.length > 0) failures.at(-1).message += `\n${help(missing)}`;
  return { failures, notes };
}
