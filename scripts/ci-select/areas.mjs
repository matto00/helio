// The area list (e2e/areas.tsv) and the part of the browser suite a pull request runs (D6). Node built-ins only.
import { resolveWeights } from "../e2e-shard/partition.mjs";
import { buildGraph, code, CONFIG, reach } from "./graph.mjs";

export const AREAS_FILE = "e2e/areas.tsv";
export const WEIGHTS_FILE = "e2e/shard-weights.tsv";
const PER_GROUP_SECONDS = 1200;
const MAX_GROUPS = 17;
const LABEL = /^browser:(.*)$/;

export const isSpec = (path) => /^e2e\/.*\.spec\.ts$/.test(path);
const isRegression = (path) => path.endsWith(".regression.spec.ts");
const DEFINES_TESTS = /(?<![\w.])test(\.(describe|only|skip|fixme)(\.\w+)*)?\s*\(/;
// Changes here are seen by the `@prod-build` job alone.
const PROD_BUILD_ONLY =
  /^(e2e\/prod-build\.guard\.ts|e2e\/support\/dbGuard.*|scripts\/ci-e2e-db-guard-selftest\.sh)$/;
const FONTS = /^e2e\/fixtures\/web-fonts\//;
// Read by no browser test: documents, tables, the on-demand device plans and the node selftests of e2e/support.
const ADDS_NOTHING =
  /^e2e\/((.*\/)?README\.md|[^/]*\.tsv|tsconfig\.json|device-plans\/.*|support\/[^/]*\.selftest\.mjs|support\/[^/]*-selftest\/.*)$/;

/** Map of spec file (relative to e2e/) to area, from `file<TAB>area` rows. */
export function parseAreas(text) {
  const rows = new Map();
  for (const line of text.split("\n")) {
    if (!line || line.startsWith("#")) continue;
    const [file, area, extra] = line.split("\t");
    if (!file || !area || extra !== undefined) throw new Error(`bad area row: ${line}`);
    if (rows.has(file)) throw new Error(`two area rows for ${file}`);
    rows.set(file, area);
  }
  return rows;
}

/** The whole list against the spec files there are (`check:e2e-areas`). `specFiles` are relative to e2e/. */
export function listProblems(text, specFiles) {
  const rows = parseAreas(text);
  const files = [...rows.keys()];
  const problems = [
    ...specFiles.filter((f) => !rows.has(f)).map((f) => `${f} has no row in ${AREAS_FILE}`),
    ...files
      .filter((f) => !specFiles.includes(f))
      .map((f) => `${AREAS_FILE} names ${f}, which does not exist`),
  ];
  if (files.join("\n") !== [...files].sort().join("\n"))
    problems.push(`${AREAS_FILE} rows are not sorted by file`);
  const areas = new Set(rows.values());
  if (areas.size < 10 || areas.size > 15)
    problems.push(`${AREAS_FILE} has ${areas.size} areas, not 10 to 15`);
  return problems;
}

/** The areas the `browser:<area>` labels ask for; an unknown one throws. */
export function labelAreas(labels, areas) {
  const known = [...new Set(areas.values())].sort();
  return labels.flatMap((label) => {
    const area = LABEL.exec(label)?.[1];
    if (area === undefined) return [];
    if (!known.includes(area))
      throw new Error(`label ${label}: unknown area, the areas are ${known.join(", ")}`);
    return [area];
  });
}

/** A spec file this change adds, removes or renames must have its row added or removed with it. */
export function checkRows(changed, tree, areas) {
  for (const path of changed.filter(isSpec)) {
    const file = path.slice("e2e/".length);
    if (tree.exists(path) === areas.has(file)) continue;
    throw new Error(
      tree.exists(path)
        ? `${path} has no row in ${AREAS_FILE}: add \`${file}<TAB><area>\``
        : `${path} was removed or renamed: take its row out of ${AREAS_FILE}`,
    );
  }
}

export const groupsFor = (seconds, files) =>
  Math.max(1, Math.min(MAX_GROUPS, files, Math.ceil(seconds / PER_GROUP_SECONDS)));

/** What one changed path means: {all}, {prod}, {spec}, {users} or nothing. */
function effect(path, tree, graph, loadedByConfig) {
  if (path === CONFIG) return { all: true };
  if (PROD_BUILD_ONLY.test(path)) return { prod: true };
  if (!path.startsWith("e2e/")) return {};
  if (loadedByConfig.has(path) || FONTS.test(path)) return { all: true };
  if (isRegression(path)) return {};
  if (ADDS_NOTHING.test(path) || !tree.exists(path)) return {};
  if (isSpec(path)) return { spec: path };
  const users = reach(graph.importers, path);
  if (users.size === 0)
    throw new Error(`${path}: no test uses it and it is not on the list of files that add nothing`);
  const specs = [...users].filter((u) => isSpec(u) && !isRegression(u));
  return { users: specs, defines: DEFINES_TESTS.test(code(tree.read(path))) };
}

/**
 * {files, groups, prodBuild} for a pull request: `files` are the spec files to run, relative to e2e/. Which of their
 * tests run is Playwright's own choice: the planner never leaves a chosen file out. `tree` is {files, exists, read} over
 * the repository; `changed` holds both names of a rename.
 */
export function planPart({ changed, labels, tree, areas, weights }) {
  checkRows(changed, tree, areas);
  const graph = buildGraph(tree);
  const loadedByConfig = reach(graph.imports, CONFIG);
  const specs = tree.files.filter((f) => isSpec(f) && !isRegression(f)).sort();
  const wantedAreas = new Set(labelAreas(labels, areas));
  const chosen = new Set();
  let asked = wantedAreas.size > 0;
  let all = false;
  let prodBuild = false;

  const rowOf = (path) => {
    const area = areas.get(path.slice("e2e/".length));
    if (area === undefined) throw new Error(`${path} has no row in ${AREAS_FILE}`);
    return area;
  };
  const prodText = (path) => code(tree.read(path)).includes("@prod-build");
  const holdsProd = (spec) => [spec, ...reach(graph.imports, spec)].some(prodText);
  for (const path of changed) {
    const found = effect(path, tree, graph, loadedByConfig);
    all ||= found.all === true;
    prodBuild ||= found.prod === true;
    if (found.spec) {
      asked = true;
      chosen.add(found.spec);
      wantedAreas.add(rowOf(found.spec));
    }
    for (const user of found.users ?? []) {
      chosen.add(user);
      // A user's `@prod-build` tests are not run by `e2e-part`, maybe all of them: its area goes with it, so that the
      // part holds dev tests too.
      if (found.defines || holdsProd(user)) wantedAreas.add(rowOf(user));
    }
  }
  for (const path of specs) {
    if (all || wantedAreas.has(areas.get(path.slice("e2e/".length)))) chosen.add(path);
  }

  const run = specs.filter((path) => chosen.has(path));
  if (asked && run.length === 0) throw new Error("the asked part holds no runnable browser test");
  prodBuild ||= all || run.some(holdsProd);

  const files = run.map((p) => p.slice("e2e/".length));
  const names = specs.map((p) => p.slice("e2e/".length));
  const { weights: seconds } = resolveWeights(names, weights);
  const total = files.reduce((sum, f) => sum + seconds.get(f), 0);
  return { files, prodBuild, groups: files.length ? groupsFor(total, files.length) : 0 };
}
