import { test } from "node:test";

import { assertFails, assertPasses, judge } from "./fixture.mjs";
import { browserTest, spec } from "./sources.mjs";

const FILE = "e2e/feature.spec.ts";
const labelled = (title, tag = "@layout") => browserTest(title, "await page.goto('/');", tag);
const around = (header, inner, comment = "") => `${comment}for (${header}) {\n${inner}\n}`;
const THEMES = 'const theme of ["light", "dark"] as const';
const fresh = (block, extra = {}) => judge(extra, { [FILE]: spec(block) });

test("loop: a theme loop around a @layout test fails and shows the comment", () => {
  assertFails(fresh(around(THEMES, labelled("t"))), "loop", /\/\/ sweep: /);
});

test("loop: a sweep comment with a reason above or on the line passes", () => {
  assertPasses(fresh(around(THEMES, labelled("t"), "// sweep: shadows differ per theme\n")));
  assertPasses(
    fresh(around(THEMES, labelled("t")).replace(") {", ") { // sweep: shadows differ per theme")),
  );
});

test("loop: a reason of fewer than three words fails", () => {
  assertFails(fresh(around(THEMES, labelled("t"), "// sweep: both themes\n")), "loop");
});

test("loop: @colour may loop over themes but not over sizes", () => {
  assertPasses(fresh(around(THEMES, labelled("t", "@colour"))));
  assertFails(fresh(around("const width of [390, 1280]", labelled("t", "@colour"))), "loop");
});

test("loop: a number list held in a const is a size loop", () => {
  const block = `const CASES = [390, 1280];\n${around("const c of CASES", labelled("t"))}`;
  assertFails(fresh(block), "loop");
});

test("loop: forEach and an awaiting map count, a plain map does not", () => {
  assertFails(fresh(`["light", "dark"].forEach((theme) => {\n${labelled("t")}\n});`), "loop");
  assertFails(
    fresh(
      browserTest(
        "t",
        "await Promise.all([390, 800].map(async (w) => await page.goto(`/${w}`)));",
        "@layout",
      ),
    ),
    "loop",
  );
  assertPasses(fresh(browserTest("t", "const d = [390, 800].map((w) => w * 2);", "@layout")));
});

test("loop: one entry and `.size` are not loops over sizes", () => {
  assertPasses(fresh(around('const theme of ["dark"] as const', labelled("t"))));
  assertPasses(fresh(around("let i = 0; i < seen.size; i++", labelled("t"))));
});

test("loop: a new test inside an old loop fails; editing the old test does not", () => {
  const old = { [FILE]: spec(around(THEMES, labelled("t"))) };
  const two = `${labelled("t")}\n${browserTest("u", "await page.reload();", "@layout")}`;
  assertFails(judge(old, { [FILE]: spec(around(THEMES, two)) }), "loop", /"u"/);
  const edited = browserTest("t", "await page.goto('/x');", "@layout");
  assertPasses(judge(old, { [FILE]: spec(around(THEMES, edited)) }));
});

test("loop: a new loop around or inside an old test fails", () => {
  const old = { [FILE]: spec(labelled("t")) };
  assertFails(judge(old, { [FILE]: spec(around(THEMES, labelled("t"))) }), "loop");
  const inside = browserTest("t", `for (${THEMES}) await page.goto(theme);`, "@layout");
  assertFails(judge(old, { [FILE]: spec(inside) }), "loop");
});

test("loop: a longer list fails, a shorter one passes", () => {
  const at = (list) => ({
    [FILE]: spec(`const WIDTHS = [${list}];\n${around("const w of WIDTHS", labelled("t"))}`),
  });
  assertFails(judge(at("390, 800"), at("390, 800, 1280")), "loop");
  assertPasses(judge(at("390, 800, 1280"), at("390, 800")));
});

test("loop: a new loop in a helper fails; a moved helper does not", () => {
  const helper = `async function paint(page) {\n  for (const width of [390, 800]) await page.goto(String(width));\n}\n`;
  const file = "e2e/support/paint.ts";
  assertFails(judge({}, { [file]: helper }), "loop", /paint/);
  assertPasses(
    judge({ [file]: helper }, { [file]: null, "e2e/support/colours.ts": `export ${helper}` }),
  );
});
