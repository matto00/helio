import { test } from "node:test";
import assert from "node:assert/strict";

import { assertFails, assertPasses, judge } from "./fixture.mjs";
import { browserTest, jestFile, spec } from "./sources.mjs";

const OLD = "e2e/hel1-old.spec.ts";
const base = { [OLD]: spec(browserTest("old one", "expect(2).toBe(2);")) };
const added = (block) => ({ [OLD]: spec(browserTest("old one", "expect(2).toBe(2);"), block) });

test("label: a new test without one fails with file, line and the choices", () => {
  const result = judge(base, added(browserTest("fresh")));
  assertFails(result, "label", /e2e\/hel1-old\.spec\.ts:5.*fresh[\s\S]*@flow.*@layout/);
});

test("label: a tag on the test passes, and so does a tag array", () => {
  assertPasses(judge(base, added(browserTest("fresh", "expect(1).toBe(1);", "@layout"))));
  assertPasses(judge(base, added(`test("a", { tag: ["@x", "@focus"] }, async () => {});`)));
});

test("label: a tag on a surrounding describe passes", () => {
  const block = `test.describe("d", { tag: "@flow" }, () => {\n${browserTest("fresh")}\n});`;
  assertPasses(judge(base, added(block)));
});

test("label: a tag that is not listed fails", () => {
  assertFails(
    judge(base, added(browserTest("fresh", "expect(1).toBe(1);", "@prod-build"))),
    "label",
  );
});

test("label: skip, fixme, only, template titles and extend-bound names are tests too", () => {
  const block = [
    "test.skip('s', async () => { await 1; });",
    "test.fixme(`t ${1}`, async () => { await 2; });",
    "const signedIn = test.extend({});",
    "signedIn.only('e', async () => { await 3; });",
    "test.skip(!process.env.X, 'not a test');",
    "test.beforeEach('hook', async () => {});",
  ].join("\n");
  assert.equal(judge(base, added(block)).failures.length, 3);
});

test("label: editing the body of an unlabelled test in an old file passes", () => {
  assertPasses(judge(base, { [OLD]: spec(browserTest("old one", "expect(3).toBe(3);")) }));
});

test("label: moving a test to another file does not make it new", () => {
  assertPasses(judge(base, { [OLD]: null, "e2e/moved.spec.ts": base[OLD] }));
});

test("label: a reworded title with the same body is not new", () => {
  assertPasses(judge(base, { [OLD]: spec(browserTest("renamed", "expect(2).toBe(2);")) }));
});

test("label: a new jest test needs none", () => {
  assertPasses(judge({}, { "frontend/src/a.test.ts": jestFile("j") }));
});

test("name: a new browser file or folder named after a ticket fails", () => {
  assertFails(judge({}, { "e2e/hel2305-thing.spec.ts": "export {};\n" }), "name", /hel2305-thing/);
  assertFails(judge({}, { "e2e/support/HEL-12/x.ts": "export {};\n" }), "name");
});

test("name: renaming a ticket file to another ticket name fails", () => {
  assertFails(judge(base, { [OLD]: null, "e2e/hel1-older.spec.ts": base[OLD] }), "name");
});

test("name: a feature name passes, and jest files are not judged", () => {
  assertPasses(
    judge({}, { "e2e/pipelines.ts": "export {};\n", "scripts/hel9.test.js": jestFile("j") }),
  );
});
