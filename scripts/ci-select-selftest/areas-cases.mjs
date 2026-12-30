// D6: the area list and the part of the browser suite a pull request runs.
import assert from "node:assert/strict";
import { groupsFor, listProblems, parseAreas, planPart } from "../ci-select/areas.mjs";
import { test } from "../ci-main-reuse-selftest/harness.mjs";
import { AREAS, WEIGHTS, makeTree } from "./fixture.mjs";

const ALL = [
  "chart-a.spec.ts",
  "chart-b.spec.ts",
  "home-a.spec.ts",
  "pipe-a.spec.ts",
  "pipe-b.spec.ts",
];
const PIPES = ["pipe-a.spec.ts", "pipe-b.spec.ts"];
const CHARTS = ["chart-a.spec.ts", "chart-b.spec.ts"];

const part = (changed, { labels = [], edit, areas = AREAS } = {}) =>
  planPart({ changed, labels, tree: makeTree(edit), areas, weights: WEIGHTS });

// [title, changed, options, files, prodBuild]
const CASES = [
  ["an edited spec runs with its area", ["e2e/chart-a.spec.ts"], {}, CHARTS, false],
  ["a label adds its area", [], { labels: ["browser:pipelines"] }, PIPES, true],
  ["other labels are ignored", [], { labels: ["dependencies"] }, [], false],
  ["a helper runs its users only", ["e2e/support/seed.ts"], {}, ["pipe-a.spec.ts"], false],
  [
    "a helper reaches users through others",
    ["e2e/support/auth.ts"],
    {},
    ["home-a.spec.ts", "pipe-a.spec.ts"],
    false,
  ],
  ["a suite helper runs its users and their areas", ["e2e/support/suite.ts"], {}, CHARTS, false],
  [
    "a fixture runs the files that name it",
    ["e2e/fixtures/data.csv"],
    {},
    ["chart-b.spec.ts"],
    false,
  ],
  ["the config runs all files", ["playwright.config.ts"], {}, ALL, true],
  ["a setup file the config loads runs all", ["e2e/support/setup.ts"], {}, ALL, true],
  ["a file the setup loads runs all", ["e2e/support/db.cjs"], {}, ALL, true],
  ["the fonts server runs all", ["e2e/fixtures/web-fonts/server.mjs"], {}, ALL, true],
  ["a fonts fixture runs all", ["e2e/fixtures/web-fonts/manifest.json"], {}, ALL, true],
  ["the build guard selects prod_build only", ["e2e/prod-build.guard.ts"], {}, [], true],
  ["a DB guard selftest selects prod_build", ["e2e/support/dbGuard.selftest.mjs"], {}, [], true],
  ["the DB guard probe selects prod_build", ["e2e/support/dbGuardProbe.mjs"], {}, [], true],
  ["the DB guard script selects prod_build", ["scripts/ci-e2e-db-guard-selftest.sh"], {}, [], true],
  [
    "files on the short list add nothing",
    [
      "e2e/README.md",
      "e2e/tsconfig.json",
      "e2e/shard-weights.tsv",
      "e2e/areas.tsv",
      "e2e/device-plans/a.devplan.ts",
      "e2e/home.regression.spec.ts",
      "e2e/support/contrast.selftest.mjs",
      "e2e/support/contrast-selftest/cases.mjs",
      "playwright.devplan.config.ts",
      "playwright.regression.config.ts",
      "frontend/src/a.ts",
    ],
    {},
    [],
    false,
  ],
  ["a helper only a device plan uses adds nothing", ["e2e/support/planOnly.ts"], {}, [], false],
  ["a deleted helper adds nothing", ["e2e/support/gone.ts"], {}, [], false],
];

export function areaTests() {
  for (const [title, changed, options, files, prodBuild] of CASES) {
    test(`part: ${title}`, () => {
      const r = part(changed, options);
      assert.deepEqual(r.files, files);
      assert.equal(r.prodBuild, prodBuild);
    });
  }

  test("part: an unused support file is red and named", () =>
    assert.throws(() => part(["e2e/support/unused.ts"]), /e2e\/support\/unused\.ts/));

  // db.cjs names the backend's env file as a fallback: the graph must neither follow nor read it.
  test("part: nothing outside e2e/ is read, however a helper names it", () => {
    const tree = makeTree({
      "e2e/support/seed.ts": 'const settings = "../../outside/settings.txt";',
      "outside/settings.txt": "x",
    });
    const read = [];
    const watched = { ...tree, read: (path) => (read.push(path), tree.read(path)) };
    planPart({
      changed: ["e2e/pipe-a.spec.ts"],
      labels: [],
      tree: watched,
      areas: AREAS,
      weights: WEIGHTS,
    });
    assert.ok(read.length > 0);
    assert.deepEqual(
      read.filter((p) => p !== "playwright.config.ts" && !p.startsWith("e2e/")),
      [],
    );
  });

  test("part: an unknown area label is red", () =>
    assert.throws(() => part([], { labels: ["browser:pipeline"] }), /unknown area.*pipelines/));

  test("part: a new spec file without a row is red", () =>
    assert.throws(
      () => part(["e2e/new.spec.ts"], { edit: { "e2e/new.spec.ts": "" } }),
      /new\.spec\.ts/,
    ));

  test("part: a removed spec file that keeps its row is red", () =>
    assert.throws(
      () => part(["e2e/pipe-a.spec.ts"], { edit: { "e2e/pipe-a.spec.ts": null } }),
      /pipe-a\.spec\.ts/,
    ));

  test("part: a removed spec file without a row adds nothing", () => {
    const areas = new Map(AREAS);
    areas.delete("pipe-a.spec.ts");
    const r = part(["e2e/pipe-a.spec.ts"], { areas, edit: { "e2e/pipe-a.spec.ts": null } });
    assert.deepEqual(r.files, []);
  });

  test("part: a missing row on an untouched file does not stop the PR", () => {
    const areas = new Map(AREAS);
    areas.delete("home-a.spec.ts");
    assert.deepEqual(part(["e2e/chart-a.spec.ts"], { areas }).files, CHARTS);
  });

  test("part: an asked part that needs a missing row is red", () => {
    const areas = new Map(AREAS);
    areas.delete("home-a.spec.ts");
    assert.throws(
      () =>
        part(["e2e/support/suite.ts"], {
          areas,
          edit: { "e2e/home-a.spec.ts": 'import "./support/suite";' },
        }),
      /home-a\.spec\.ts/,
    );
  });

  test("part: an asked part with no runnable file is red", () => {
    const areas = new Map([["home.regression.spec.ts", "home"]]);
    assert.throws(() => part([], { labels: ["browser:home"], areas }), /no .*test/i);
  });

  test("part: groups are the weighted time over 1200 s, 1 to 17, never more than the files", () => {
    assert.equal(groupsFor(10, 5), 1);
    assert.equal(groupsFor(1200, 5), 1);
    assert.equal(groupsFor(1201, 5), 2);
    assert.equal(groupsFor(3000, 2), 2);
    assert.equal(groupsFor(99999, 400), 17);
  });

  test("part: the result carries its groups", () => {
    assert.equal(part([], { labels: ["browser:pipelines"] }).groups, 2);
    assert.equal(part(["e2e/chart-a.spec.ts"]).groups, 1);
  });

  test("areas: the list is read, and bad rows throw", () => {
    assert.deepEqual([...parseAreas("# c\na.spec.ts\thome\n")], [["a.spec.ts", "home"]]);
    for (const bad of ["a.spec.ts home", "a.spec.ts\t", "a.spec.ts\th\na.spec.ts\th"])
      assert.throws(() => parseAreas(bad));
  });

  test("areas: the whole-list check names missing rows, extra rows, order and the area count", () => {
    const names = Array.from({ length: 12 }, (_, i) => `f${String(i).padStart(2, "0")}.spec.ts`);
    const rows = (list) => list.map((f, i) => `${f}\tarea${i}`).join("\n");
    assert.deepEqual(listProblems(rows(names), names), []);
    assert.match(listProblems(rows(names.slice(1)), names).join(), /f00\.spec\.ts has no row/);
    assert.match(listProblems(rows(names), names.slice(1)).join(), /f00\.spec\.ts, which does not/);
    assert.match(listProblems(rows([...names].reverse()), names).join(), /sorted/);
    assert.match(listProblems(rows(names.slice(0, 9)), names.slice(0, 9)).join(), /10 to 15/);
  });
}
