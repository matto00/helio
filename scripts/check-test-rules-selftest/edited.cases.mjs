// A test retitled and edited in the same file: the last matching round (design D4).
import { test } from "node:test";
import assert from "node:assert/strict";

import { assertFails, assertPasses, judge } from "./fixture.mjs";
import { browserTest, scalaSpec, spec } from "./sources.mjs";

const FILE = "frontend/src/kinds.test.ts";

const block = (title, lines) =>
  `it(${JSON.stringify(title)}, async () => {\n  ${lines.join("\n  ")}\n});\n`;

const LIST = [
  "const response = await listKinds(client);",
  "expect(response.status).toBe(200);",
  "expect(response.items).toHaveLength(11);",
  'expect(response.items.map((i) => i.kind)).toContain("csv");',
  'expect(response.items.map((i) => i.kind)).toContain("rest");',
];
const TWELVE = LIST.map((line) => line.replace("(11)", "(12)"));

const OTHER = [
  "const view = renderPicker();",
  'await userEvent.click(view.getByRole("button"));',
  'expect(view.getByRole("alert")).toBeVisible();',
  "expect(onPick).not.toHaveBeenCalled();",
  "expect(store.getState().kinds.error).toBeDefined();",
];

const title = (n) => `returns all ${n} source kinds`;
const base = { [FILE]: block(title(11), LIST) };
const notes = (result) => result.notes.join("\n");

test("edited: a retitled test with an edited body pairs, and the note holds both titles", () => {
  const result = judge(base, { [FILE]: block(title(12), TWELVE) });
  assertPasses(result);
  assert.match(notes(result), /"returns all 11 source kinds".*"returns all 12 source kinds"/);
});

test("edited: nearly every line kept pairs even under a new title", () => {
  const many = [...LIST, "expect(a).toBe(1);", "expect(b).toBe(2);", "expect(c).toBe(3);"];
  const edited = many.map((line) => line.replace("(11)", "(12)"));
  assertPasses(judge({ [FILE]: block(title(11), many) }, { [FILE]: block("lists them", edited) }));
});

const EXTRA = [
  "await userEvent.click(view.getByTestId(response.items[0].kind));",
  "expect(onPick).toHaveBeenCalledTimes(1);",
  "expect(store.getState().kinds.picked).toBeDefined();",
  "await userEvent.keyboard(escape);",
];

// The old lines are all kept, but under half of the two bodies are shared once enough is added.
test("edited: a test extended and retitled in place pairs, and the note says what was kept", () => {
  const extended = block("lists the kinds and lets one be picked", [...LIST, ...EXTRA]);
  const result = judge(base, { [FILE]: extended });
  assertPasses(result);
  assert.match(notes(result), /all 11.*lets one be picked.*100% of the old lines kept, 71% alike/);
});

test("edited: a longer test that keeps few of the old lines leaves the old one removed", () => {
  const most = block("lets one be picked", [...LIST.slice(0, 4), ...EXTRA, ...OTHER]);
  assertFails(judge(base, { [FILE]: most }), "removal", /all 11/);
  const short = { [FILE]: block("counts", LIST.slice(0, 3)) };
  const swallowed = block("lets one be picked", [...LIST.slice(0, 3), ...EXTRA]);
  assertFails(judge(short, { [FILE]: swallowed }), "removal", /counts/);
});

test("edited: a test inside one over three times its size stays removed, and the big one needs a label", () => {
  const E2E = "e2e/kinds.spec.ts";
  const file = (name, lines) => ({ [E2E]: spec(browserTest(name, lines.join("\n  "))) });
  const many = Array.from({ length: 11 }, (_, i) => `expect(row${i}).toBeVisible();`);
  const result = judge(file("counts", LIST), file("walks every row", [...LIST, ...many]));
  assertFails(result, "removal", /counts/);
  assertFails(result, "label", /walks every row/);
});

test("edited: a test replaced by a different check stays removed", () => {
  assertFails(judge(base, { [FILE]: block("shows the failure", OTHER) }), "removal", /all 11/);
  assertFails(judge(base, { [FILE]: block(title(12), OTHER) }), "removal", /all 11/);
});

test("edited: half the lines under an unrelated title stays removed", () => {
  const half = [...LIST.slice(0, 3), "expect(a).toBe(1);", "expect(b).toBe(2);"];
  assertFails(judge(base, { [FILE]: block("shows the failure", half) }), "removal", /all 11/);
});

test("edited: of two candidates the closer one wins, not the first", () => {
  const farther = [...LIST.slice(0, 3), "expect(a).toBe(1);", "expect(b).toBe(2);"];
  const two = `${block(title(10), farther)}${block(title(12), TWELVE)}`;
  const result = judge(base, { [FILE]: two });
  assertPasses(result);
  assert.match(notes(result), /"returns all 11 source kinds".*"returns all 12 source kinds"/);
  assert.doesNotMatch(notes(result), /all 10/);
});

test("edited: a similar test in another file does not pair", () => {
  const changes = { [FILE]: "export {};\n", "frontend/src/b.test.ts": block(title(12), TWELVE) };
  assertFails(judge(base, changes), "removal", /all 11/);
});

test("edited: a renamed file still pairs its retitled and edited test", () => {
  const before = `${block(title(11), LIST)}${block("stays", OTHER)}`;
  const after = `${block(title(12), TWELVE)}${block("stays", OTHER)}`;
  assertPasses(judge({ [FILE]: before }, { [FILE]: null, "frontend/src/c.test.ts": after }));
});

test("edited: a body of three lines or fewer needs the lines and the title", () => {
  const short = (name, lines) => ({ [FILE]: block(name, lines) });
  const three = (n) => ["const n = count();", "expect(n).toBeGreaterThan(0);", `check(${n});`];
  const old = short("has all 11 source kinds", three(11));
  assertPasses(judge(old, short("has all 12 source kinds", three(12))));
  assertFails(judge(old, short("refuses a stranger", three(12))), "removal");
  const one = (n) => [`expect(count()).toBe(${n});`];
  const changed = short("has all 12 source kinds", one(12));
  assertFails(judge(short("has all 11 source kinds", one(11)), changed), "removal");
});

test("edited: shared closing brackets alone never pair two tests", () => {
  const braces = (name, word) => ({
    [FILE]: block(name, [
      `${word}Outer(() => {`,
      `${word}Inner(() => {`,
      "});",
      "});",
      `${word}Later(() => {`,
      "});",
      `${word}Done();`,
    ]),
  });
  const result = judge(braces(title(11), "one"), braces(title(12), "two"));
  assertFails(result, "removal");
});

test("edited: a Scala test retitled and edited in place pairs", () => {
  const X = "backend/src/test/scala/com/x/KindsSpec.scala";
  const body = (n) => `
    val r = list()
    r.status shouldBe 200
    r.items should have size ${n}
    r.items should contain("csv")`;
  const spec = (n) => scalaSpec(`  "return all ${n} source kinds" in {${body(n)}\n  }`);
  assertPasses(judge({ [X]: spec(11) }, { [X]: spec(12) }));
});

test("edited: half the lines and a half-alike title stays removed", () => {
  const half = [...LIST.slice(0, 3), "expect(a).toBe(1);", "expect(b).toBe(2);"];
  // 3 of 5 title words are shared (60%): under the 80% a half-kept body needs.
  assertFails(
    judge(base, { [FILE]: block("returns all 11 brand names", half) }),
    "removal",
    /all 11/,
  );
});
