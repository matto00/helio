// D4: one case per row of the table, from branch name and changed files to the selection's outputs.
import assert from "node:assert/strict";
import { COVERED } from "../ci-sbt-selftest-needed.mjs";
import { suitesFor } from "../ci-select/paths.mjs";
import { select } from "../ci-select/plan.mjs";
import { test } from "../ci-main-reuse-selftest/harness.mjs";
import { AREAS, WEIGHTS, makeTree } from "./fixture.mjs";

const FRONT = "frontend/src/a.ts";
const BACK = "backend/src/main/scala/com/helio/app/Main.scala";
const REASON = "Full-test reason: routing changes";
const FLAGS = ["hygiene", "docs", "frontend", "backend", "browser", "prod_build", "part", "sweep"];

const run = (branch, changed, more = {}) =>
  select({
    event: "pull_request",
    branch,
    changed,
    labels: [],
    body: "",
    tree: makeTree({ "docs/releases/v1.2.3.md": "notes", ...more.edit }),
    areas: AREAS,
    weights: WEIGHTS,
    ...more,
  });

const on = (out) => FLAGS.filter((f) => out[f] === "true");

// [title, branch, changed, more, kind, outputs that are true]
const ROWS = [
  ["docs", "docs/x/HEL-1", ["docs/a.md", "openspec/a.md"], {}, "docs", "docs"],
  ["frontend", "task/frontend/x/HEL-1", [FRONT], {}, "frontend", "hygiene frontend"],
  [
    "frontend, backend files",
    "task/frontend/x/HEL-1",
    [FRONT, BACK],
    {},
    "frontend",
    "hygiene frontend backend",
  ],
  ["backend", "task/backend/x/HEL-1", [BACK], {}, "backend", "hygiene backend"],
  [
    "backend, frontend files",
    "task/backend/x/HEL-1",
    [BACK, FRONT],
    {},
    "backend",
    "hygiene frontend backend",
  ],
  [
    "backend with openspec files",
    "task/backend/x/HEL-1",
    [BACK, "openspec/changes/a.md"],
    {},
    "backend",
    "hygiene backend",
  ],
  ["no suite", "bug/x/HEL-1", [BACK], {}, "both", "hygiene frontend backend"],
  ["dependabot", "dependabot/npm_and_yarn/x", [FRONT], {}, "both", "hygiene frontend backend"],
  ["stack", "stack/STACK-1/a1/HEL-1", [FRONT], {}, "both", "hygiene frontend backend"],
  [
    "full-test",
    "task/full-test/x/HEL-1",
    [FRONT],
    { body: REASON },
    "full-test",
    "hygiene frontend backend browser prod_build",
  ],
  [
    "rc",
    "rc/1.2.3/HEL-1",
    ["docs/releases/v1.2.3.md"],
    {},
    "rc",
    "hygiene frontend backend browser prod_build sweep",
  ],
  [
    "frontend with a part",
    "task/frontend/x/HEL-1",
    ["e2e/chart-a.spec.ts"],
    {},
    "frontend",
    "hygiene frontend part",
  ],
  [
    "backend with a part that holds a prod-build test",
    "task/backend/x/HEL-1",
    [BACK],
    { labels: ["browser:pipelines"] },
    "backend",
    "hygiene backend prod_build part",
  ],
  [
    "the build guard alone",
    "bug/x/HEL-1",
    ["e2e/prod-build.guard.ts"],
    {},
    "both",
    "hygiene frontend backend prod_build",
  ],
];

export function planTests() {
  // The sbt hang selftest runs in `backend-compile`, so a change it covers must select the backend suite.
  test("plan: every path the sbt hang selftest covers adds the backend suite", () => {
    for (const path of COVERED) {
      const file = path.endsWith("/") ? `${path}any` : path;
      assert.ok(suitesFor(file).includes("backend"), file);
    }
  });

  for (const [title, branch, changed, more, kind, expected] of ROWS) {
    test(`plan: ${title}`, () => {
      const out = run(branch, changed, more);
      assert.equal(out.kind, kind);
      assert.deepEqual(on(out), expected.split(" "));
      for (const flag of FLAGS) assert.match(out[flag], /^(true|false)$/);
      if (out.part !== "true") return;
      assert.ok(JSON.parse(out.part_files).length > 0 && JSON.parse(out.part_shards).length > 0);
    });
  }

  test("plan: a push to main runs hygiene, frontend and backend, whatever changed", () => {
    const out = select({ event: "push" });
    assert.equal(out.kind, "main");
    assert.deepEqual(on(out), ["hygiene", "frontend", "backend"]);
  });

  test("plan: no part leaves the part outputs empty", () => {
    const out = run("task/frontend/x/HEL-1", [FRONT]);
    assert.equal(out.part_files, "");
    assert.equal(out.part_shards, "");
  });

  for (const branch of ["docs/x/HEL-1", "task/frontend/x/HEL-1"]) {
    // `--no-renames` gives a rename as both names.
    const changed = [BACK, "docs/moved.md"];
    test(`plan: a file moved out of backend/ on ${branch}`, () => {
      if (branch.startsWith("docs/")) assert.throws(() => run(branch, changed), /app\/Main\.scala/);
      else assert.equal(run(branch, changed).backend, "true");
    });
  }

  const RED = [
    ["an empty file list", "bug/x/HEL-1", [], {}, /empty/],
    ["no file list", "bug/x/HEL-1", undefined, {}, /empty|list/],
    ["a README outside docs on docs/", "docs/x/HEL-1", ["frontend/src/README.md"], {}, /README/],
    ["a skill on docs/", "docs/x/HEL-1", [".claude/skills/x/SKILL.md"], {}, /SKILL\.md/],
    ["a test-read page on docs/", "docs/x/HEL-1", ["docs/helio-mcp-npm.md"], {}, /helio-mcp-npm/],
    [
      "a browser label on docs/",
      "docs/x/HEL-1",
      ["docs/a.md"],
      { labels: ["browser:home"] },
      /docs/,
    ],
    ["full-test without a reason", "task/full-test/x/HEL-1", [FRONT], {}, /Full-test reason:/],
    ["rc without its notes", "rc/1.2.3/HEL-1", [FRONT], {}, /docs\/releases\/v1\.2\.3\.md/],
    [
      "rc whose notes are deleted",
      "rc/1.2.3/HEL-1",
      ["docs/releases/v1.2.3.md"],
      { edit: { "docs/releases/v1.2.3.md": null } },
      /docs\/releases\/v1\.2\.3\.md/,
    ],
    [
      "an unknown label on full-test",
      "task/full-test/x/HEL-1",
      [FRONT],
      { body: REASON, labels: ["browser:nope"] },
      /unknown area/,
    ],
    [
      "a new spec without a row on full-test",
      "task/full-test/x/HEL-1",
      ["e2e/new.spec.ts"],
      { body: REASON, edit: { "e2e/new.spec.ts": "" } },
      /new\.spec\.ts/,
    ],
    ["a malformed name", "task/frontned/x/HEL-1", [FRONT], {}, /full-test/],
  ];
  for (const [title, branch, changed, more, message] of RED) {
    test(`plan: ${title} is red`, () => assert.throws(() => run(branch, changed, more), message));
  }
}
