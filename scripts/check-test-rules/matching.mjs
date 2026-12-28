// Which test at head is which test at base (design D4). What is left over is new, or removed.
import { editedFrom } from "./similar.mjs";

const flatten = (files) =>
  [...files.values()].flatMap((file) => file.tests.map((test) => ({ file, test })));

/**
 * `{ pairs, added, removed, notes }`. `pairs` maps a head test to its base test. One test is paired at most once, in
 * four rounds: the same file and title; then another file with the same title and body; then another file with the
 * same title; then the same body; then, in the same file only, a body that is clearly the same test, edited.
 */
export function matchTests({ base, head, changes }) {
  const renamed = new Map(
    changes.filter((c) => c.basePath && c.headPath).map((c) => [c.basePath, c.headPath]),
  );
  const pairs = new Map();
  const notes = [];
  let removed = flatten(base);
  let added = flatten(head);
  const sameFile = (b, h) => (renamed.get(b.file.path) ?? b.file.path) === h.file.path;
  const sameTitle = (b, h) => b.test.title === h.test.title;
  const sameBody = (b, h) => b.test.body !== null && b.test.body === h.test.body;
  const rounds = [
    (b, h) => sameFile(b, h) && sameTitle(b, h) && sameBody(b, h),
    (b, h) => sameFile(b, h) && sameTitle(b, h),
    (b, h) => sameTitle(b, h) && sameBody(b, h),
    (b, h) => sameTitle(b, h),
    (b, h) => sameBody(b, h),
  ];
  for (const same of rounds) {
    removed = removed.filter((b) => {
      const index = added.findIndex((h) => h.file.kind === b.file.kind && same(b, h));
      if (index < 0) return true;
      const [h] = added.splice(index, 1);
      pairs.set(h.test, b.test);
      if (!sameFile(b, h) && (!sameBody(b, h) || !sameTitle(b, h))) {
        const how = sameTitle(b, h)
          ? "the same title, but a different body"
          : `the same body, under the title "${h.test.title}"`;
        notes.push(
          `"${b.test.title}" in ${b.file.path} is paired with a test in ${h.file.path}: ${how}`,
        );
      }
      return false;
    });
  }
  // Closest first, over every candidate, so an early near-miss can't take the place of the real edit.
  const candidates = removed.flatMap((b) =>
    added
      .filter((h) => h.file.kind === b.file.kind && sameFile(b, h))
      .map((h) => ({ b, h, alike: editedFrom(b.test, h.test) }))
      .filter((c) => c.alike),
  );
  candidates.sort((x, y) => y.alike.lines - x.alike.lines || y.alike.title - x.alike.title);
  const taken = new Set();
  for (const { b, h, alike } of candidates) {
    if (taken.has(b.test) || taken.has(h.test)) continue;
    taken.add(b.test).add(h.test);
    pairs.set(h.test, b.test);
    notes.push(
      `${h.file.path}: "${b.test.title}" -> "${h.test.title}" is paired as one test, edited ` +
        `(${Math.round(alike.kept * 100)}% of the old lines kept, ${Math.round(alike.lines * 100)}% alike); ` +
        "check that it still catches the same fault",
    );
  }
  removed = removed.filter((b) => !taken.has(b.test));
  added = added.filter((h) => !taken.has(h.test));
  return { pairs, added, removed, notes };
}
