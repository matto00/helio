// Mutation runs for check:dependabot. Run from the repo root:
//   node <this file> <empty work directory outside the source tree>
// Part 1 switches off one rule at a time in a COPY of the check and runs the
// self-test there. Part 2 breaks the real config, in memory, and runs the check.
import { cpSync, mkdirSync, readFileSync, writeFileSync } from "node:fs";
import { execFileSync } from "node:child_process";
import { join, resolve } from "node:path";

const work = resolve(process.argv[2]);
const DIR = "check-dependabot-groups";

const rules = [
  ["known keys", "check.mjs", "checkKeys(block, errors);", ""],
  ["security groups", "check.mjs", "checkSecurityGroups(block, errors);", ""],
  ["family group: levels and members", "check.mjs", "checkFamilyGroups(block, resolved, dependencies, errors);", ""],
  ["update levels", "check.mjs", "checkLevels(versionGroups, new Set(resolved.map((r) => r.group)), errors);", ""],
  ["one group per name", "check.mjs", "checkOneGroupPerName(versionGroups, dependencies, errors);", ""],
  ["bundle coverage", "rules.mjs", "familyMembers, errors) {", "familyMembers, errors) { return;"],
  ["missing package.json", "check.mjs", "errors.push(`no package.json", "void (`no package.json"],
  ["exclude-patterns honoured", "matcher.mjs", 'group["exclude-patterns"] ?? []', "[]"],
  ["directories", "check.mjs", "update.directories ?? [update.directory]", "[update.directory]"],
  ["ignore: unknown key", "rules.mjs", "if (!IGNORE_KEYS.has(key))", "if (false)"],
  ["ignore: no dependency-name", "rules.mjs", "if (!name) {", "if (false) {"],
  ["ignore: wrong update type", "rules.mjs", "if (!IGNORE_TYPES.has(type))", "if (false)"],
  ["ignore: new versions rule", "rules.mjs", "if (rule.versions !== undefined && !oldRule)", "if (false)"],
  ["ignore: no update-types", "rules.mjs", "if (types.length === 0 && rule.versions === undefined)", "if (false)"],
  ["repeated key", "yaml.mjs", "if (Object.hasOwn(obj, key))", "if (false)"],
  ["line left over", "yaml.mjs", "if (used < tokens.length)", "if (false)"],
  ["overlapping groups, no manifest", "rules.mjs", "of overlappingPatterns(broad, narrow))", "of [])"],
  ["required blocks", "check.mjs", "of ecosystems) {", "of []) {"],
  ["applies-to values", "rules.mjs", "else if (appliesTo !== undefined", "else if (false && appliesTo !== undefined"],
  ["schedule interval", "check.mjs", "checkSchedule(block, errors);", ""],
  ["wrapped lists joined", "yaml.mjs", "joinFlowSequences(tokenize(text))", "tokenize(text)"],
  ["unclosed list reason", "yaml.mjs", "if (!next ||", "if (!next) break; if (false &&"],
  ["both directory keys", "rules.mjs", '"directory" in block.update &&', "false &&"],
];

console.log("rule switched off -> self-test cases that fail");
for (const [i, [name, file, from, to]] of rules.entries()) {
  const dir = join(work, `m${i}`);
  mkdirSync(dir, { recursive: true });
  for (const entry of [DIR, `${DIR}.mjs`, `${DIR}.selftest.mjs`])
    cpSync(join("scripts", entry), join(dir, entry), { recursive: true });
  const path = join(dir, DIR, file);
  const source = readFileSync(path, "utf8");
  // Spaces in `from` stand for any white space, so formatting does not matter.
  const pattern = new RegExp(from.replace(/[.*+?^${}()|[\]\\]/g, "\\$&").replace(/ /g, "\\s*"));
  if (!pattern.test(source)) throw new Error(`mutation "${name}" did not apply`);
  writeFileSync(path, source.replace(pattern, () => to));
  let output;
  try {
    output = execFileSync("node", [join(dir, `${DIR}.selftest.mjs`)], { encoding: "utf8" });
  } catch (error) {
    output = error.stdout;
  }
  const failed = [...output.matchAll(/FAIL {2}\((\w+)\)/g)].map((m) => m[1]);
  console.log(`  ${name}: ${failed.length ? `RED ${failed.join(" ")}` : "SURVIVED"}`);
}

const { checkDependabotGroups } = await import(resolve("scripts", `${DIR}.mjs`));
const configText = readFileSync(".github/dependabot.yml", "utf8");
const manifests = Object.fromEntries(
  ["/", "/frontend", "/helio-mcp"].map((d) => [
    `npm:${d}`,
    JSON.parse(readFileSync(`.${d === "/" ? "" : d}/package.json`, "utf8")),
  ]),
);
const major = `      npm-major:
        patterns: ["*"]
        update-types: ["major"]
  - package-ecosystem: "github-actions"`;
const breaks = [
  ["a major group beside the npm bundle", `  - package-ecosystem: "github-actions"`, major],
  ["react-dom not excluded from the bundle", `          - "react-dom"\n          - "@types/react*"\n          - "@model`, `          - "@types/react*"\n          - "@model`],
  ["no update-types on the npm bundle", `          - "zod"\n        update-types: ["minor", "patch"]`, `          - "zod"`],
  ["a family group with update-types", `          - "@types/react*"\n      # The SDK`, `          - "@types/react*"\n        update-types: ["minor"]\n      # The SDK`],
  ["no markdown group", `      markdown:\n        patterns:\n          - "react-markdown"\n          - "remark-gfm"\n`, ""],
  ["a security group", `      github-actions-minor-patch:`, `      sec:\n        applies-to: security-updates\n      github-actions-minor-patch:`],
  ["a misspelled key", "    open-pull-requests-limit: 15", "    open-pull-request-limit: 15"],
  ["a directory without a package.json", `"/helio-mcp"]`, `"/helio-mcp", "/e2e"]`],
  ["no sbt bundle level", `          - "org.scala-sbt:sbt"\n        update-types: ["minor", "patch"]`, `          - "org.scala-sbt:sbt"`],
];
console.log("\nreal config broken -> first error of the check");
for (const [name, from, to] of breaks) {
  if (!configText.includes(from)) throw new Error(`config mutation "${name}" did not apply`);
  const { errors } = checkDependabotGroups({ configText: configText.replace(from, to), manifests });
  const shown = errors.find((e) => /matches 2 groups/.test(e)) ?? errors[0];
  console.log(`  ${name}: ${errors.length ? `RED (${errors.length}) ${shown}` : "SURVIVED"}`);
}
console.log(`\nunbroken config: ${checkDependabotGroups({ configText, manifests }).errors.length} errors`);
