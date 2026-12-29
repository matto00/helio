#!/usr/bin/env node
// Asserts the shape of `.github/dependabot.yml`:
//   1. A co-versioned family resolves to one group that takes every level and
//      nothing else, so it cannot arrive as separate PRs built against each
//      other's old versions (HEL-898).
//   2. No name matches two groups, whatever their order: an open group PR
//      blocks its names for every other group.
//   3. Every other group takes only minor and patch, and every package outside
//      the families is in one. No group takes security updates.
//   4. Every production dependency is in a family or in DECLARED_INDEPENDENT,
//      so the family table cannot silently miss one.
//   5. What GitHub would reject, or what would hide updates unseen, fails here:
//      unknown or repeated keys, wrong values, a missing update block, an `ignore`
//      rule without `update-types` or with `versions`, and an `allow` list.
//
// No YAML dependency, by design: this runs as a `.husky/pre-commit` gate in
// linked worktrees where the root `node_modules` may be absent entirely. The
// parser below is a purpose-built subset parser scoped to this one file's
// shape, not a general YAML implementation.
//
// Usage: node check-dependabot-groups.mjs [repoRoot]

import { existsSync, readFileSync } from "node:fs";
import { join, dirname } from "node:path";
import { fileURLToPath } from "node:url";

import { blocksOf, checkDependabotGroups, manifestKey } from "./check-dependabot-groups/check.mjs";
import { DECLARED_FAMILIES } from "./check-dependabot-groups/declared.mjs";
import { parseDependabotYaml } from "./check-dependabot-groups/yaml.mjs";

// The selftest and any importer keep the entry's original export surface.
export { DECLARED_FAMILIES, DECLARED_INDEPENDENT } from "./check-dependabot-groups/declared.mjs";
export { checkDependabotGroups } from "./check-dependabot-groups/check.mjs";
export { matchesPattern } from "./check-dependabot-groups/matcher.mjs";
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
  let blocks = [];
  try {
    blocks = blocksOf(parseDependabotYaml(configText));
  } catch {
    // The check below reports the parse error.
  }
  const npmDirectories = blocks.filter((b) => b.ecosystem === "npm").flatMap((b) => b.directories);
  for (const directory of npmDirectories) {
    const path = join(repoRoot, directory.replace(/^\//, ""), "package.json");
    // A missing file is left out here, and the check reports the directory.
    if (existsSync(path)) {
      manifests[manifestKey("npm", directory)] = JSON.parse(readFileSync(path, "utf8"));
    }
  }

  const { errors } = checkDependabotGroups({ configText, manifests });
  if (errors.length > 0) {
    console.error("check-dependabot-groups: FAILED\n");
    for (const error of errors) console.error(`  - ${error}`);
    console.error(
      `\n${errors.length} problem(s). See docs/dependency-management.md and the comments in .github/dependabot.yml.`,
    );
    process.exit(1);
  }
  console.log(
    `check-dependabot-groups: OK — ${DECLARED_FAMILIES.length} declared families each resolve to their own group; one group per name; every production dependency accounted for.`,
  );
}

if (process.argv[1] && fileURLToPath(import.meta.url) === process.argv[1]) {
  main();
}
