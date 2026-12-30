// A small browser-test tree, in memory, for the part and plan cases.
const FILES = {
  "playwright.config.ts": [
    'import { port } from "./e2e/support/host";',
    'export default { globalSetup: ["./e2e/support/setup.ts"], command: `node e2e/fixtures/web-fonts/server.mjs` };',
    "// e2e/prod-build.guard.ts is matched by a pattern, not loaded by name",
  ].join("\n"),
  "e2e/support/host.ts": "export const port = 1;",
  "e2e/support/setup.ts": 'import { run } from "./cleanup";',
  "e2e/support/cleanup.ts": 'const db = require("./db.cjs");',
  "e2e/support/db.cjs": "module.exports = {};",
  "e2e/support/auth.ts": "export const signIn = 1;",
  "e2e/support/seed.ts": 'import { signIn } from "./auth";',
  "e2e/support/suite.ts": 'export function suite() {\n  test("a case of the suite", () => {});\n}',
  "e2e/support/dbGuard.selftest.mjs": "",
  "e2e/support/dbGuardProbe.mjs": "",
  "e2e/support/contrast.selftest.mjs": 'import "./contrast-selftest/cases.mjs";',
  "e2e/support/contrast-selftest/cases.mjs": "",
  "e2e/support/planOnly.ts": "",
  "e2e/support/unused.ts": "",
  "e2e/fixtures/web-fonts/server.mjs": "",
  "e2e/fixtures/web-fonts/manifest.json": "{}",
  "e2e/fixtures/data.csv": "a",
  "e2e/device-plans/a.devplan.ts": 'import "../support/planOnly";',
  "e2e/prod-build.guard.ts": "",
  "e2e/README.md": "",
  "e2e/tsconfig.json": "{}",
  "e2e/shard-weights.tsv": "",
  "e2e/pipe-a.spec.ts": 'import { seed } from "./support/seed";',
  "e2e/pipe-b.spec.ts": 'test("b @prod-build", () => {});\ntest("b on the dev server", () => {});',
  "e2e/chart-a.spec.ts": 'import { suite } from "./support/suite";\nsuite();',
  "e2e/chart-b.spec.ts": 'const csv = "./fixtures/data.csv";',
  "e2e/home-a.spec.ts": 'import { signIn } from "./support/auth";',
  "e2e/home.regression.spec.ts": "",
};

export const AREAS = new Map([
  ["pipe-a.spec.ts", "pipelines"],
  ["pipe-b.spec.ts", "pipelines"],
  ["chart-a.spec.ts", "charts"],
  ["chart-b.spec.ts", "charts"],
  ["home-a.spec.ts", "home"],
  ["home.regression.spec.ts", "home"],
]);

export const WEIGHTS = new Map([
  ["pipe-a.spec.ts", 1500],
  ["pipe-b.spec.ts", 1500],
  ["chart-a.spec.ts", 100],
  ["chart-b.spec.ts", 100],
  ["home-a.spec.ts", 10],
]);

/** `edit` may add (path: text) or delete (path: null). */
export function makeTree(edit = {}) {
  const files = { ...FILES, ...edit };
  for (const [path, text] of Object.entries(files)) if (text === null) delete files[path];
  return {
    files: Object.keys(files),
    exists: (path) => Object.hasOwn(files, path),
    read: (path) => files[path],
  };
}
