// D3's two drift checks over the real tree, and the mutations that show they can fail.
import assert from "node:assert/strict";
import { suitesFor, TOP_LEVEL } from "../ci-select/paths.mjs";
import { test } from "../ci-main-reuse-selftest/harness.mjs";
import { driftProblems, repoTree } from "./drift.mjs";

const without = (prefix, dropped) => (path) => {
  const suites = suitesFor(path);
  return path.startsWith(prefix) ? suites.filter((s) => s !== dropped) : suites;
};

export function driftTests() {
  let tree;
  const real = () => (tree ??= repoTree());

  test("drift: every tracked top-level entry is named in the map", () => {
    const top = [...new Set(real().tracked.map((f) => f.split("/")[0]))];
    assert.deepEqual(
      top.filter((entry) => !TOP_LEVEL.includes(entry)),
      [],
    );
  });

  test("drift: every file or directory a test names maps to that test's suite", () => {
    assert.deepEqual(driftProblems(real(), suitesFor), []);
  });

  for (const [prefix, suite] of [
    ["backend/src/main/scala/com/helio/domain/steps/", "frontend"],
    ["helio-mcp/src/", "backend"],
    ["docs/user-reference-inventory.md", "backend"],
    ["docs/helio-mcp-npm.md", "frontend"],
    ["shared-test-fixtures/", "backend"],
  ]) {
    test(`drift: dropping ${suite} from ${prefix} is found`, () => {
      const problems = driftProblems(real(), without(prefix, suite));
      assert.ok(problems.length > 0, "the mutation went unnoticed");
    });
  }

  test("drift: a mention needs its entry on the reviewed list", () => {
    const problems = driftProblems(real(), suitesFor, []);
    assert.match(problems.join("\n"), /SqlTab\.test\.tsx names docs\/sql-source-roles\.md/);
  });
}
