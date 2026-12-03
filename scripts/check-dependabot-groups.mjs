#!/usr/bin/env node
// Asserts that every co-versioned production dependency family in
// `.github/dependabot.yml` resolves to exactly ONE Dependabot group, so a
// family that must upgrade together cannot arrive as separate PRs that each
// build its own member against the others' old versions (HEL-898: four
// `@fortawesome/*` PRs, two of which failed `frontend` with
// `TS2322: Type 'IconDefinition' is not assignable to type 'IconProp'`).
//
// Three failure modes, all enforced here rather than asked for in a comment:
//   1. A declared family's members resolve to different groups, or to none.
//   2. A declared member is absent from the manifest for its directory --
//      a stale declaration, which is how the table below would rot into
//      decoration.
//   3. A manifest `dependencies` entry that is on neither the family table
//      nor `DECLARED_INDEPENDENT`. This is the control: `react-grid-layout`
//      was missed by a hand-written enumeration of exactly this table while
//      a PR bumping it was open, so the enumeration is not trusted to be
//      complete -- it is checked.
//
// Group assignment reimplements Dependabot's documented FIRST-MATCH-WINS
// semantics over declaration order, which is why group ordering in the YAML
// is load-bearing: a `dependency-type: development` catch-all declared ahead
// of a pattern group captures every devDependency the pattern group meant to
// claim (`@types/react*`).
//
// No YAML dependency, by design: this runs as a `.husky/pre-commit` gate in
// linked worktrees where the root `node_modules` may be absent entirely. The
// parser below is a purpose-built subset parser scoped to this one file's
// shape, not a general YAML implementation.
//
// Usage: node check-dependabot-groups.mjs [repoRoot]

import { readFileSync } from "node:fs";
import { join, dirname } from "node:path";
import { fileURLToPath } from "node:url";

import { checkDependabotGroups, manifestKey } from "./check-dependabot-groups/check.mjs";
import { DECLARED_FAMILIES } from "./check-dependabot-groups/declared.mjs";
import { parseDependabotYaml } from "./check-dependabot-groups/yaml.mjs";

// The selftest and any importer keep the entry's original export surface.
export { DECLARED_FAMILIES, DECLARED_INDEPENDENT } from "./check-dependabot-groups/declared.mjs";
export {
  assignGroup,
  checkDependabotGroups,
  matchesPattern,
} from "./check-dependabot-groups/check.mjs";
export { parseDependabotYaml } from "./check-dependabot-groups/yaml.mjs";

// ---------------------------------------------------------------------------
// CLI
// ---------------------------------------------------------------------------

function main() {
  const repoRoot = process.argv[2] ?? join(dirname(fileURLToPath(import.meta.url)), "..");
  const configPath = join(repoRoot, ".github/dependabot.yml");
  const configText = readFileSync(configPath, "utf8");

  const manifests = {};
  // Derived from the config's own npm entries so a newly added directory is coverage-checked
  // rather than silently skipped.
  const npmDirectories = (parseDependabotYaml(configText).updates ?? [])
    .filter((u) => u["package-ecosystem"] === "npm")
    .map((u) => u.directory);
  for (const directory of npmDirectories) {
    const path = join(repoRoot, directory.replace(/^\//, ""), "package.json");
    try {
      manifests[manifestKey("npm", directory)] = JSON.parse(readFileSync(path, "utf8"));
    } catch {
      // A directory with no manifest is simply not coverage-checked; the
      // family loop reports it explicitly if a family needed it.
    }
  }

  const { errors } = checkDependabotGroups({ configText, manifests });
  if (errors.length > 0) {
    console.error("check-dependabot-groups: FAILED\n");
    for (const error of errors) console.error(`  - ${error}`);
    console.error(
      `\n${errors.length} problem(s). Co-versioned families must upgrade in one PR; see openspec design.md Decision 1.`,
    );
    process.exit(1);
  }
  console.log(
    `check-dependabot-groups: OK — ${DECLARED_FAMILIES.length} declared families each resolve to a single group; every production dependency accounted for.`,
  );
}

if (process.argv[1] && fileURLToPath(import.meta.url) === process.argv[1]) {
  main();
}
