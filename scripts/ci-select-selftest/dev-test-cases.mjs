// A part is run with `--project=dev`, which leaves `@prod-build` tests out. Playwright's own list decides what runs; the
// planner only sees to it that the part of a changed helper always holds files with dev tests.
import assert from "node:assert/strict";
import { execFileSync } from "node:child_process";
import { fileURLToPath } from "node:url";
import { gitChildEnv } from "../lib/git-child-env.mjs";
import { planPart } from "../ci-select/areas.mjs";
import { browserTables, workingTree } from "../ci-select/inputs.mjs";
import { test } from "../ci-main-reuse-selftest/harness.mjs";
import { AREAS, WEIGHTS, makeTree } from "./fixture.mjs";

const PROD = 'test("p", { tag: "@prod-build" }, async ({ page }) => {});';

function part(changed, { edit, areas = [] } = {}) {
  const files = {
    "e2e/support/csp.ts": "export const csp = 1;",
    "e2e/csp.spec.ts": `import { csp } from "./support/csp";\n${PROD}`,
    ...edit,
  };
  return planPart({
    changed,
    labels: [],
    tree: makeTree(files),
    areas: new Map([...AREAS, ["csp.spec.ts", "home"], ...areas]),
    weights: WEIGHTS,
  });
}

// Each holds a test the dev project runs beside a `@prod-build` one: none may be taken out of a part.
const FORMS = [
  ["a test.fail", `test.fail("d", async () => {});\n${PROD}`],
  [
    "an untagged test given its body by name",
    `const body = async () => {};\ntest("d", body);\n${PROD}`,
  ],
  ["a test under another name", `const phone = test;\nphone("d", async () => {});\n${PROD}`],
  [
    "a tag set under a condition",
    'for (const p of [false, true]) test("d", { tag: [...(p ? ["@prod-build"] : [])] }, async () => {});',
  ],
];

// The files `playwright.config.ts` keeps out of every run by name (the regression harnesses are a pattern there).
const IGNORED = [
  "hel665-message-composer.spec.ts",
  "hel666-single-assistant-entry.spec.ts",
  "hel716-panel-detail-tall-viewport-footer.spec.ts",
  "hel908-full-flow.spec.ts",
  "hel909-output-picker-panel-sheet.spec.ts",
  "hel912-lanes-rejoin.spec.ts",
  "hel968-multi-root-editor-flow.spec.ts",
];

function realTree() {
  const root = fileURLToPath(new URL("../../", import.meta.url));
  const real = workingTree(root);
  const texts = new Map();
  const read = (path) => texts.get(path) ?? texts.set(path, real.read(path)).get(path);
  const tree = { ...real, read };
  const tables = browserTables(tree);
  // Surely holds a dev test: run by name, and never says `@prod-build`.
  const clean = (file) =>
    !IGNORED.includes(file) &&
    !file.endsWith(".regression.spec.ts") &&
    !read(`e2e/${file}`).includes("@prod-build");
  const plan = (path) => planPart({ changed: [path], labels: [], tree, ...tables });
  return { root, read, clean, plan, areas: tables.areas };
}

export function devTestCases() {
  test("part: a helper used by a @prod-build spec brings that spec's area", () => {
    const r = part(["e2e/support/csp.ts"]);
    assert.deepEqual([r.files, r.prodBuild], [["csp.spec.ts", "home-a.spec.ts"], true]);
  });

  for (const [title, text] of FORMS) {
    test(`part: ${title} stays in the part`, () => {
      const r = part(["e2e/csp.spec.ts"], { edit: { "e2e/csp.spec.ts": text } });
      assert.ok(r.files.includes("csp.spec.ts"), r.files.join());
    });
  }

  let real;
  const tree = () => (real ??= realTree());

  test("part: the selftest's quarantine list is the config's", () => {
    const named = tree()
      .read("playwright.config.ts")
      .matchAll(/^\s*"\*\*\/([\w-]+\.spec\.ts)",/gm);
    assert.deepEqual(Array.from(named, (m) => m[1]).sort(), [...IGNORED].sort());
  });

  test("part: every area holds a spec that surely has a dev test", () => {
    const { areas, clean } = tree();
    const covered = new Set([...areas].filter(([file]) => clean(file)).map(([, area]) => area));
    assert.deepEqual(
      [...new Set(areas.values())].filter((area) => !covered.has(area)),
      [],
    );
  });

  for (const [helper, area] of [
    ["e2e/support/cspViolations.ts", "accounts"],
    ["e2e/support/hel1683-regex-main-thread.ts", "pipelines"],
  ]) {
    test(`part: ${helper} brings ${area}, dev tests included`, () => {
      const { plan, areas, clean } = tree();
      const r = plan(helper);
      assert.ok(
        r.files.some((f) => areas.get(f) === area && clean(f)),
        r.files.join(),
      );
      assert.equal(r.prodBuild, true);
    });
  }

  test("part: every file under e2e/ changed alone plans without a throw, with a dev test if any", () => {
    const { root, plan, clean } = tree();
    const tracked = execFileSync("git", ["ls-files", "-z", "--", "e2e"], {
      cwd: root,
      env: gitChildEnv(),
      encoding: "utf8",
    })
      .split("\0")
      .filter(Boolean);
    assert.ok(tracked.length > 300);
    const bad = [];
    for (const path of tracked) {
      const { files } = plan(path);
      if (files.length > 0 && !files.some(clean)) bad.push(`${path}: ${files.join(" ")}`);
    }
    assert.deepEqual(bad, []);
  });
}
