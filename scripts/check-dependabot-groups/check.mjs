// Dependabot group assignment and the family/coverage check (moved verbatim from
// check-dependabot-groups.mjs).
import { DECLARED_FAMILIES, DECLARED_INDEPENDENT } from "./declared.mjs";
import { parseDependabotYaml } from "./yaml.mjs";

// ---------------------------------------------------------------------------
// Dependabot group assignment
// ---------------------------------------------------------------------------

/**
 * Match a Dependabot group pattern against a package name. Anchored at BOTH
 * ends with `*` as the only wildcard: an unanchored/substring matcher would
 * let a wrong config pass for the wrong reason (design.md Decision 2).
 */
export function matchesPattern(pattern, name) {
  const source =
    "^" +
    pattern
      .split("*")
      .map((part) => part.replace(/[.*+?^${}()|[\]\\]/g, "\\$&"))
      .join(".*") +
    "$";
  return new RegExp(source).test(name);
}

/**
 * Reimplements Dependabot's first-match-wins assignment over the groups of one
 * update config, in DECLARATION ORDER. Returns the group name, or null when the
 * package falls into no group (an individual PR).
 */
export function assignGroup(packageName, groups, manifest) {
  for (const [groupName, spec] of Object.entries(groups ?? {})) {
    if (!spec) continue;
    const patterns = spec.patterns ?? [];
    if (patterns.some((p) => matchesPattern(p, packageName))) return groupName;
    const dependencyType = spec["dependency-type"];
    if (dependencyType === "development" && manifest.devDependencies?.[packageName]) {
      return groupName;
    }
    if (dependencyType === "production" && manifest.dependencies?.[packageName]) {
      return groupName;
    }
  }
  return null;
}

function findUpdate(config, ecosystem, directory) {
  return (config.updates ?? []).find(
    (u) => u["package-ecosystem"] === ecosystem && u.directory === directory,
  );
}

export function manifestKey(ecosystem, directory) {
  return `${ecosystem}:${directory}`;
}

/**
 * @param {object} args
 * @param {string} args.configText raw `.github/dependabot.yml` contents
 * @param {Record<string, object>} args.manifests keyed by `${ecosystem}:${directory}`
 * @param {object[]} [args.families]
 * @param {object[]} [args.independents]
 * @returns {{ errors: string[] }}
 */
export function checkDependabotGroups({
  configText,
  manifests,
  families = DECLARED_FAMILIES,
  independents = DECLARED_INDEPENDENT,
}) {
  const errors = [];
  let config;
  try {
    config = parseDependabotYaml(configText);
  } catch (err) {
    return { errors: [`could not parse .github/dependabot.yml: ${err.message}`] };
  }

  for (const family of families) {
    const update = findUpdate(config, family.ecosystem, family.directory);
    if (!update) {
      errors.push(
        `family "${family.name}": no ${family.ecosystem} update config for directory "${family.directory}"`,
      );
      continue;
    }
    const manifest = manifests[manifestKey(family.ecosystem, family.directory)];
    if (!manifest) {
      errors.push(
        `family "${family.name}": no manifest available for "${family.directory}" — cannot resolve dependency-type groups`,
      );
      continue;
    }

    const assignments = new Map();
    for (const member of family.members) {
      const declared =
        manifest.dependencies?.[member] !== undefined ||
        manifest.devDependencies?.[member] !== undefined;
      if (!declared) {
        errors.push(
          `family "${family.name}": declared member "${member}" is not in ${family.directory}/package.json — stale declaration`,
        );
        continue;
      }
      assignments.set(member, assignGroup(member, update.groups, manifest));
    }

    const ungrouped = [...assignments].filter(([, g]) => g === null).map(([m]) => m);
    if (ungrouped.length > 0) {
      errors.push(
        `family "${family.name}" is split/ungrouped: ${ungrouped.join(", ")} resolve to no group in ${family.ecosystem} ${family.directory} — each would arrive as its own PR`,
      );
    }
    const groupNames = [...new Set([...assignments.values()].filter((g) => g !== null))];
    if (groupNames.length > 1) {
      const detail = [...assignments]
        .map(([m, g]) => `${m} -> ${g === null ? "(none)" : g}`)
        .join(", ");
      errors.push(
        `family "${family.name}" is split across ${groupNames.length} groups (${groupNames.join(", ")}): ${detail}`,
      );
    }
  }

  for (const update of config.updates ?? []) {
    const ecosystem = update["package-ecosystem"];
    const directory = update.directory;
    const manifest = manifests[manifestKey(ecosystem, directory)];
    if (!manifest) continue;
    const covered = new Set();
    for (const family of families) {
      if (family.ecosystem === ecosystem && family.directory === directory) {
        for (const member of family.members) covered.add(member);
      }
    }
    for (const entry of independents) {
      if (entry.ecosystem === ecosystem && entry.directory === directory) {
        for (const pkg of entry.packages) covered.add(pkg);
      }
    }
    for (const pkg of Object.keys(manifest.dependencies ?? {})) {
      if (!covered.has(pkg)) {
        errors.push(
          `unaccounted production dependency "${pkg}" in ${directory}/package.json — add it to a declared family or to DECLARED_INDEPENDENT with a justification`,
        );
      }
    }
  }

  return { errors };
}
