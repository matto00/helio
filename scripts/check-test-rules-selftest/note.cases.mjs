// Rule 6, the second answer: `"behaviour removed": "<what>"` in place of a survivor (design D8, owner 2026-12-27).
import { test } from "node:test";
import assert from "node:assert/strict";

import { assertFails, assertPasses, judge } from "./fixture.mjs";
import { entry, jestFile, NOTE, noteEntry } from "./sources.mjs";

const A = "frontend/src/a.test.ts";
const base = { [A]: jestFile("one", "two") };
const removeTwo = { [A]: jestFile("one") };
const two = [{ file: A, title: "two" }];
const what = "the CSV export button was deleted";
const notes = (result) => result.notes.join("\n");
const accepted = (result) => result.notes.filter((n) => n.startsWith("behaviour removed"));

test("note: a valid note passes and is printed with the test, the file and what", () => {
  const result = judge(base, { ...removeTwo, [NOTE]: noteEntry(two, what) });
  assertPasses(result);
  assert.deepEqual(accepted(result), [
    `behaviour removed (check that it is true): "two" in ${A}: ${what} [${NOTE}]`,
  ]);
});

test("note: a note over several lines is printed on one", () => {
  const changes = { ...removeTwo, [NOTE]: noteEntry(two, "gone\ncheck-test-rules: OK") };
  assert.match(notes(judge(base, changes)), /gone check-test-rules: OK \[/);
});

const empty = [
  ["empty", ""],
  ["blank", "  \n "],
  ["the unfilled template", "which feature was deleted or which change was reverted"],
  ["the placeholder", "<what>"],
  ["only invisible characters", "\u200b\u2060\ufeff\u00ad\u3164\u2800"],
];

for (const [name, value] of empty) {
  test(`note: a note that is ${name} fails`, () => {
    const result = judge(base, { ...removeTwo, [NOTE]: noteEntry(two, value) });
    assertFails(result, "removal", /"behaviour removed" must say/);
    assert.deepEqual(accepted(result), []);
  });
}

test("note: a survivor's fault of only invisible characters fails", () => {
  const changes = { ...removeTwo, [NOTE]: entry(two, { file: A, title: "one" }, "\u200b\u2060") };
  assertFails(judge(base, changes), "removal", /"fault" must say/);
});

test("note: an entry with both answers, neither, or a note that is no text fails", () => {
  const survivor = { file: A, title: "one" };
  const both = { removed: two, survivor, fault: "broke it", "behaviour removed": what };
  const shapes = [
    both,
    { removed: two, survivor, "behaviour removed": what },
    { removed: two, fault: "broke it", "behaviour removed": what },
    { removed: two },
    { removed: two, "behaviour removed": null },
    { removed: two, "behaviour removed": 5 },
  ];
  for (const shape of shapes) {
    const result = judge(base, { ...removeTwo, [NOTE]: JSON.stringify([shape]) });
    assertFails(result, "removal", /an entry must be exactly/);
    assertFails(result, "removal", /removed test "two" has no survivor and no note/);
    assert.deepEqual(accepted(result), []);
  }
});

test("note: a removed test with neither fails and is offered both ways", () => {
  const result = judge(base, removeTwo);
  assertFails(result, "removal", /removed test "two" has no survivor and no note/);
  assertFails(result, "removal", /"survivor": \{ "file": "<file>"/);
  assertFails(result, "removal", /"behaviour removed": "which feature was deleted or which change/);
  assertFails(result, "removal", /only when a feature was deleted or a change reverted, so no/);
  assertFails(result, "removal", /owner's yes, with either answer/);
});

test("note: it covers only the test it names exactly", () => {
  const changes = { ...removeTwo, [NOTE]: noteEntry([{ file: A, title: "Two" }], what) };
  const result = judge(base, changes);
  assertFails(result, "removal", /removed test "two"/);
  assert.match(notes(result), /"Two" in .* is not removed by this change/);
  assert.deepEqual(accepted(result), []);
});

test("note: a second entry for one test is judged too, as for survivors", () => {
  const list = [...JSON.parse(noteEntry(two, what)), ...JSON.parse(noteEntry(two, "  "))];
  const twice = judge(base, { ...removeTwo, [NOTE]: JSON.stringify(list) });
  assertFails(twice, "removal", /must say/);
  const survivor = { file: A, title: "one" };
  const mixed = [...JSON.parse(entry(two, survivor)), ...JSON.parse(noteEntry(two, what))];
  const result = judge(base, { ...removeTwo, [NOTE]: JSON.stringify(mixed) });
  assertPasses(result);
  assert.equal(accepted(result).length, 1);
});
