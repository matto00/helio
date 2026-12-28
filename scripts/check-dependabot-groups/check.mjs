// The check of .github/dependabot.yml: families and coverage, judged per
// directory, plus the group rules in rules.mjs.
import { DECLARED_FAMILIES, DECLARED_INDEPENDENT } from "./declared.mjs";
import { namesOfGroupsMatching } from "./matcher.mjs";
import {
  checkBundleCoverage,
  checkIgnore,
  checkKeys,
  checkLevels,
  checkOneGroupPerName,
  checkSchedule,
  checkSecurityGroups,
} from "./rules.mjs";
import { parseDependabotYaml } from "./yaml.mjs";

export function manifestKey(ecosystem, directory) {
  return `${ecosystem}:${directory}`;
}

/** The update blocks of a parsed config, with `directory` and `directories` alike. */
export function blocksOf(config) {
  return (config.updates ?? []).map((update) => ({
    update,
    ecosystem: update["package-ecosystem"],
    directories: update.directories ?? [update.directory],
    groups: Object.entries(update.groups ?? {}).map(([name, spec]) => ({ name, ...spec })),
  }));
}

function dependenciesOf(manifest, directory) {
  const of = (field, type) =>
    Object.keys(manifest[field] ?? {}).map((name) => ({ name, type, directory }));
  return [...of("dependencies", "production"), ...of("devDependencies", "development")];
}

/**
 * The family's members resolve to one group, which is returned; otherwise the
 * reason is recorded.
 */
function familyGroup(family, block, manifest, errors) {
  const assignments = new Map();
  const present = dependenciesOf(manifest, family.directory);
  for (const member of family.members) {
    const found = present.find((d) => d.name === member);
    if (!found) {
      errors.push(
        `family "${family.name}": declared member "${member}" is not in ${family.directory}/package.json — stale declaration`,
      );
      continue;
    }
    assignments.set(member, namesOfGroupsMatching(block.groups, member, found.type));
  }

  const ungrouped = [...assignments].filter(([, g]) => g.length === 0).map(([m]) => m);
  if (ungrouped.length > 0) {
    errors.push(
      `family "${family.name}" is split/ungrouped: ${ungrouped.join(", ")} resolve to no group in ${family.ecosystem} ${family.directory} — each would arrive as its own PR`,
    );
  }
  const names = [...new Set([...assignments.values()].flat())];
  if (names.length > 1) {
    const detail = [...assignments]
      .map(([m, g]) => `${m} -> ${g.join("+") || "(none)"}`)
      .join(", ");
    errors.push(
      `family "${family.name}" is split across ${names.length} groups (${names.join(", ")}): ${detail}`,
    );
  }
  return names.length === 1 && ungrouped.length === 0 ? names[0] : null;
}

/** A family's group takes every level, and only the packages of its family. */
function checkFamilyGroups(block, resolved, dependencies, errors) {
  for (const name of new Set(resolved.map((r) => r.group))) {
    const group = block.groups.find((g) => g.name === name);
    const families = resolved.filter((r) => r.group === name).map((r) => r.family);
    if (group["update-types"]) {
      errors.push(
        `family "${families[0].name}": its group "${name}" sets update-types — a major would leave the family behind`,
      );
    }
    for (const dependency of dependencies) {
      if (namesOfGroupsMatching([group], dependency.name, dependency.type).length === 0) continue;
      const here = families.filter((f) => f.directory === dependency.directory);
      if (here.length === 0) {
        errors.push(
          `"${dependency.name}" in ${dependency.directory} is not a declared member of family "${families[0].name}", whose group matches it`,
        );
      }
      for (const family of here) {
        if (!family.members.includes(dependency.name))
          errors.push(
            `group "${name}" of family "${family.name}" also matches "${dependency.name}", which is not in the family`,
          );
      }
    }
  }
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
  ecosystems = ["npm", "github-actions", "sbt"],
}) {
  const errors = [];
  let blocks;
  try {
    blocks = blocksOf(parseDependabotYaml(configText));
  } catch (err) {
    return { errors: [`could not parse .github/dependabot.yml: ${err.message}`] };
  }

  for (const ecosystem of ecosystems) {
    if (!blocks.some((b) => b.ecosystem === ecosystem))
      errors.push(`no update block for "${ecosystem}" — its updates would stop unseen`);
  }

  for (const family of families) {
    if (
      !blocks.some(
        (b) => b.ecosystem === family.ecosystem && b.directories.includes(family.directory),
      )
    ) {
      errors.push(
        `family "${family.name}": no ${family.ecosystem} update config for directory "${family.directory}"`,
      );
    } else if (!manifests[manifestKey(family.ecosystem, family.directory)]) {
      errors.push(
        `family "${family.name}": no manifest available for "${family.directory}" — cannot resolve its groups`,
      );
    }
  }

  const inDirectory = (list, ecosystem, directory) =>
    list.filter((x) => x.ecosystem === ecosystem && x.directory === directory);

  for (const block of blocks) {
    const { ecosystem, directories } = block;
    const dependencies = [];
    const resolved = [];
    for (const directory of ecosystem === "npm" ? directories : []) {
      const manifest = manifests[manifestKey(ecosystem, directory)];
      if (!manifest) {
        errors.push(`no package.json for npm directory "${directory}"`);
        continue;
      }
      dependencies.push(...dependenciesOf(manifest, directory));

      const covered = new Set([
        ...inDirectory(families, ecosystem, directory).flatMap((f) => f.members),
        ...inDirectory(independents, ecosystem, directory).flatMap((i) => i.packages),
      ]);
      for (const name of Object.keys(manifest.dependencies ?? {})) {
        if (!covered.has(name)) {
          errors.push(
            `unaccounted production dependency "${name}" in ${directory}/package.json — add it to a declared family or to DECLARED_INDEPENDENT with a justification`,
          );
        }
      }
      for (const family of inDirectory(families, ecosystem, directory)) {
        const group = familyGroup(family, block, manifest, errors);
        if (group) resolved.push({ family, group });
      }
    }

    checkKeys(block, errors);
    checkSchedule(block, errors);
    checkIgnore(block, errors);
    checkSecurityGroups(block, errors);
    const versionGroups = {
      ...block,
      groups: block.groups.filter((g) => g["applies-to"] !== "security-updates"),
    };
    checkFamilyGroups(block, resolved, dependencies, errors);
    checkLevels(versionGroups, new Set(resolved.map((r) => r.group)), errors);
    checkOneGroupPerName(versionGroups, dependencies, errors);
    checkBundleCoverage(
      versionGroups,
      dependencies,
      (directory) => new Set(inDirectory(families, ecosystem, directory).flatMap((f) => f.members)),
      errors,
    );
  }

  return { errors };
}
