// Rules that need no family table: known keys and values, ignore rules, update
// levels, one group per name, and a patch-and-minor group for every update.
import { matchesEverything, matchesPattern, namesOfGroupsMatching } from "./matcher.mjs";

// The keys in the SchemaStore schema. GitHub reports a bad file only after the merge.
const BLOCK_KEYS = new Set(
  [
    "allow assignees commit-message cooldown directories directory exclude-paths groups ignore",
    "insecure-external-code-execution labels milestone multi-ecosystem-group name",
    "open-pull-requests-limit package-ecosystem patterns pull-request-branch-name rebase-strategy",
    "registries schedule target-branch vendor versioning-strategy",
  ]
    .join(" ")
    .split(" "),
);
const GROUP_KEYS = new Set([
  "applies-to",
  "dependency-type",
  "patterns",
  "exclude-patterns",
  "update-types",
  "group-by",
]);

const takesPatchAndMinor = (group) =>
  ["patch", "minor"].every((level) => (group["update-types"] ?? []).includes(level));

export function checkKeys(block, errors) {
  if ("directory" in block.update && "directories" in block.update)
    errors.push(
      `the ${block.ecosystem} block sets both directory and directories — GitHub rejects the file`,
    );
  for (const key of Object.keys(block.update)) {
    if (!BLOCK_KEYS.has(key))
      errors.push(`unknown key "${key}" in the ${block.ecosystem} block — GitHub rejects the file`);
  }
  for (const group of block.groups) {
    for (const key of Object.keys(group)) {
      if (key !== "name" && !GROUP_KEYS.has(key))
        errors.push(`unknown key "${key}" in group "${group.name}" — GitHub rejects the file`);
    }
  }
}

export function checkSecurityGroups(block, errors) {
  for (const group of block.groups) {
    const appliesTo = group["applies-to"];
    if (appliesTo === "security-updates")
      errors.push(
        `group "${group.name}" sets applies-to: security-updates — security updates arrive on their own`,
      );
    else if (appliesTo !== undefined && appliesTo !== "version-updates")
      errors.push(`group "${group.name}" sets applies-to "${appliesTo}" — GitHub rejects the file`);
  }
}

const INTERVALS = new Set("daily weekly monthly quarterly semiannually yearly cron".split(" "));

export function checkSchedule(block, errors) {
  const interval = block.update.schedule?.interval;
  if (!INTERVALS.has(interval))
    errors.push(
      `the ${block.ecosystem} block sets schedule interval "${interval}" — GitHub rejects the file`,
    );
}

const IGNORE_KEYS = new Set(["dependency-name", "update-types", "versions"]);
const IGNORE_TYPES = new Set(
  ["major", "minor", "patch"].map((level) => `version-update:semver-${level}`),
);
// `versions` hides security fixes too. These npm rules did before the check; add none.
const VERSIONS_RULES = new Set([
  "typescript",
  "eslint",
  "@eslint/js",
  "js-yaml",
  "react-grid-layout",
]);

export function checkIgnore(block, errors) {
  for (const entry of [block.update.ignore ?? []].flat()) {
    const rule = typeof entry === "object" && entry ? entry : {};
    const name = rule["dependency-name"];
    const of = `of the ${block.ecosystem} block`;
    if (!name) {
      errors.push(`an ignore rule ${of} has no dependency-name`);
      continue;
    }
    const at = `ignore rule "${name}" ${of}`;
    for (const key of Object.keys(rule)) {
      if (!IGNORE_KEYS.has(key))
        errors.push(`unknown key "${key}" in ${at} — GitHub rejects the file`);
    }
    const types = [rule["update-types"] ?? []].flat();
    for (const type of types) {
      if (!IGNORE_TYPES.has(type))
        errors.push(`${at} lists update type "${type}" — GitHub rejects the file`);
    }
    const oldRule = block.ecosystem === "npm" && VERSIONS_RULES.has(name);
    if (rule.versions !== undefined && !oldRule)
      errors.push(`${at} uses versions, which hides security fixes — use update-types`);
    if (types.length === 0 && rule.versions === undefined)
      errors.push(`${at} has no update-types, so it hides every update, security fixes included`);
  }
}

/** Every group that is not a family's group says which levels it takes, never `major`. */
export function checkLevels(block, familyGroups, errors) {
  for (const group of block.groups) {
    if (familyGroups.has(group.name)) continue;
    const types = group["update-types"];
    if (!types) {
      errors.push(
        `group "${group.name}" sets no update-types, so a major would join it — only a family group may`,
      );
      continue;
    }
    for (const type of [types].flat()) {
      if (type !== "minor" && type !== "patch")
        errors.push(
          `group "${group.name}" lists update type "${type}" — only "minor" and "patch"; a major arrives on its own`,
        );
    }
  }
}

/** An open group PR blocks every name it matches for all other groups, so a name has one group. */
export function checkOneGroupPerName(block, dependencies, errors) {
  if (block.ecosystem === "npm") {
    const byName = new Map();
    for (const { name, type } of dependencies) {
      const groups = byName.get(name) ?? new Set();
      byName.set(name, groups);
      for (const group of namesOfGroupsMatching(block.groups, name, type)) groups.add(group);
    }
    for (const [name, groups] of byName) {
      if (groups.size > 1)
        errors.push(`"${name}" matches ${groups.size} groups (${[...groups].join(", ")})`);
    }
    return;
  }
  // No manifest to read: compare every pair of groups.
  const everything = block.groups.filter(matchesEverything);
  if (everything.length > 1) {
    const names = everything.map((g) => g.name).join(", ");
    errors.push(`${everything.length} groups match every ${block.ecosystem} dependency (${names})`);
  }
  for (const broad of block.groups) {
    for (const narrow of block.groups) {
      if (broad === narrow || (matchesEverything(broad) && matchesEverything(narrow))) continue;
      for (const pattern of overlappingPatterns(broad, narrow))
        errors.push(
          `pattern "${pattern}" of group "${narrow.name}" is not excluded from "${broad.name}"`,
        );
    }
  }
}

/** The patterns of `narrow` that a pattern of `broad` also takes. */
function overlappingPatterns(broad, narrow) {
  const excluded = broad["exclude-patterns"] ?? [];
  return (narrow.patterns ?? ["*"]).filter(
    (pattern) =>
      (broad.patterns ?? ["*"]).some((p) => matchesPattern(p, pattern)) &&
      !excluded.some((e) => matchesPattern(e, pattern)),
  );
}

/** Patches and minors outside the families arrive in a bundle. */
export function checkBundleCoverage(block, dependencies, familyMembers, errors) {
  if (block.ecosystem !== "npm") {
    if (!block.groups.some((g) => (g.patterns ?? []).includes("*") && takesPatchAndMinor(g)))
      errors.push(`${block.ecosystem} has no minor and patch group with patterns ["*"]`);
    return;
  }
  const bundles = block.groups.filter(takesPatchAndMinor);
  for (const { name, type, directory } of dependencies) {
    if (familyMembers(directory).has(name)) continue;
    if (namesOfGroupsMatching(bundles, name, type).length === 0)
      errors.push(`"${name}" in ${directory} matches no minor and patch group`);
  }
}
