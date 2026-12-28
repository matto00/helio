// Which groups of one update block take a dependency name.

/**
 * Match a Dependabot group pattern against a package name. Anchored at BOTH
 * ends with `*` as the only wildcard, so a substring cannot pass by accident.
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

/** `type` is "production" or "development"; `update-types` is not looked at here. */
export function groupMatches(group, name, type) {
  if ((group["exclude-patterns"] ?? []).some((p) => matchesPattern(p, name))) return false;
  if (group.patterns && !group.patterns.some((p) => matchesPattern(p, name))) return false;
  return group["dependency-type"] === undefined || group["dependency-type"] === type;
}

/** For ecosystems without a manifest we can read. */
export const matchesEverything = (group) => !group.patterns || group.patterns.includes("*");

export function namesOfGroupsMatching(groups, name, type) {
  return groups.filter((g) => groupMatches(g, name, type)).map((g) => g.name);
}
