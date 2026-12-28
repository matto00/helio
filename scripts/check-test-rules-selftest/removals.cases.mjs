import { test } from "node:test";
import assert from "node:assert/strict";

import { assertFails, assertPasses, judge } from "./fixture.mjs";
import { browserTest, entry, jestFile, NOTE, spec } from "./sources.mjs";

const A = "frontend/src/a.test.ts";
const B = "frontend/src/b.test.ts";
const base = { [A]: jestFile("one", "two"), [B]: jestFile("three") };
const removeTwo = { [A]: jestFile("one") };
const two = [{ file: A, title: "two" }];
const one = { file: A, title: "one" };

test("removal: no survivor fails, prints the entry and the owner's-yes warning", () => {
  const result = judge(base, removeTwo);
  assertFails(
    result,
    "removal",
    /"removed": \[\{ "file": "frontend\/src\/a\.test\.ts", "title": "two" \}\]/,
  );
  assertFails(
    result,
    "removal",
    /sign-in, permissions, row-level security, secrets, billing and data loss/,
  );
  assertFails(result, "removal", /openspec\/changes\/archive\/<date>-<name>\/removed-tests\.json/);
});

test("removal: an entry with a survivor and a fault passes, from either path", () => {
  assertPasses(judge(base, { ...removeTwo, [NOTE]: entry(two, one) }));
  const archived = "openspec/changes/archive/2026-01-01-x/removed-tests.json";
  assertPasses(judge(base, { ...removeTwo, [archived]: entry(two, one) }));
});

test("removal: a survivor that does not exist fails and names the entry", () => {
  const result = judge(base, { ...removeTwo, [NOTE]: entry(two, { file: A, title: "nine" }) });
  assertFails(result, "removal", /nine/);
});

test("removal: a survivor that the change also removes fails", () => {
  assertFails(judge(base, { [A]: "export {};\n", [NOTE]: entry(two, one) }), "removal", /"one"/);
});

test("removal: a second test with the same title in the same file can survive", () => {
  const twin = { [A]: `${jestFile("dup")}it("dup", () => { expect(2).toBe(2); });\n` };
  const changes = {
    [A]: jestFile("dup"),
    [NOTE]: entry([{ file: A, title: "dup" }], { file: A, title: "dup" }),
  };
  assertPasses(judge(twin, changes));
});

test("removal: any other shape of entry fails, and so does the unfilled template", () => {
  assertFails(judge(base, { [NOTE]: "{}" }), "removal", /removed-tests\.json/);
  assertFails(
    judge(base, { [NOTE]: JSON.stringify([{ removed: two, reverted: true }]) }),
    "removal",
  );
  const unfilled = entry(two, one, "what was broken on purpose, and where the red run is");
  assertFails(judge(base, { ...removeTwo, [NOTE]: unfilled }), "removal", /fault/);
});

test("removal: an entry for a test the change keeps is a note", () => {
  const result = judge(base, { [NOTE]: entry(two, one) });
  assertPasses(result);
  assert.match(result.notes.join("\n"), /two/);
});

test("removal: a removed .spec.ts jest test fails", () => {
  const file = "helio-mcp/src/x.spec.ts";
  assertFails(judge({ [file]: jestFile("p", "q") }, { [file]: jestFile("p") }), "removal", /"q"/);
});

test("removal: a test that changes kind from browser to jest is a removal", () => {
  const old = { "e2e/feature.spec.ts": spec(browserTest("kind")) };
  const changes = { "e2e/feature.spec.ts": null, [B]: `${jestFile("three", "kind")}` };
  assertFails(judge({ ...base, ...old }, changes), "removal", /kind/);
});

test("removal: moved, split and reworded tests are not removals", () => {
  assertPasses(
    judge(base, {
      [A]: null,
      [B]: jestFile("three", "one"),
      "frontend/src/c.test.ts": jestFile("two"),
    }),
  );
  const reworded = base[A].replace('it("two"', 'it("two, said better"');
  assertPasses(judge(base, { [A]: reworded }));
});

test("removal: same title in another file with another body is paired and noted", () => {
  const moved = `${jestFile("three")}it("two", () => { expect(5).toBe(5); });\n`;
  const result = judge(base, { ...removeTwo, [B]: moved });
  assertPasses(result);
  assert.match(result.notes.join("\n"), /different bod/);
});

test("removal: a test file that can't be parsed fails and is named", () => {
  assertFails(judge(base, { [A]: "it('x', () => {\n" }), "parse", /a\.test\.ts/);
});

test("removal: a changed test file with no recognised test is named in a note", () => {
  const file = "frontend/src/table.test.ts";
  const result = judge({ [file]: "rows(1);\n" }, { [file]: "rows(2);\n" });
  assertPasses(result);
  assert.match(result.notes.join("\n"), /table\.test\.ts/);
});
