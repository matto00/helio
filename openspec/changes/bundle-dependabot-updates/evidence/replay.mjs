// Replays the last 100 real Dependabot PRs (prs.json) under a dependabot.yml, with
// the parser and matcher of check:dependabot.
//
//   node <this file> <config.yml> [--from YYYY-MM-DD] [--major-group]
//
// Run it from the repo root. --major-group adds a group for majors beside each
// bundle and drops the rules that hold majors, to show what that shape costs.
import { readFileSync } from "node:fs";
import { basename, resolve } from "node:path";

const { matchesPattern, parseDependabotYaml } = await import(
  resolve("scripts/check-dependabot-groups.mjs")
);

const [configPath, ...flags] = process.argv.slice(2);
const from = flags.includes("--from") ? flags[flags.indexOf("--from") + 1] : "2026-08-27";
const majorGroup = flags.includes("--major-group");
const END = Date.parse("2026-12-28T00:00Z");
const WEEKS = (END - Date.parse(`${from}T00:00Z`)) / 6048e5;
// Weeks start on Thursday, so the Sunday (npm, actions) and Monday (sbt) runs share one.
const weekOf = (at) => Math.floor((Date.parse(at) - Date.parse("2026-08-27T00:00Z")) / 6048e5);

// CI runs, from the same data: 104 runs on 56 PRs without a major; 151 on 29
// with one; upload-artifact (927 and 1144) 38 runs in 11.1 open weeks; a PR with
// several updates that stays red, 129 runs in 65.6 open weeks.
const RUNS_GREEN_PR = 104 / 56;
const RUNS_MAJOR_PR = 151 / 29;
const RUNS_UPLOAD_ARTIFACT_WEEK = 38 / 11.1;
const RUNS_RED_BUNDLE_WEEK = 129 / 65.6;

const prs = JSON.parse(readFileSync(new URL("prs.json", import.meta.url), "utf8"));
const config = parseDependabotYaml(readFileSync(configPath, "utf8"));

const blocks = config.updates.map((u) => {
  const groups = Object.entries(u.groups ?? {}).map(([name, spec]) => ({ name, ...spec }));
  let ignore = u.ignore ?? [];
  const bundle = groups.find((g) => g["update-types"] && (g.patterns ?? []).includes("*"));
  if (majorGroup && bundle) {
    groups.push({ ...bundle, name: `${bundle.name}-major`, "update-types": ["major"] });
    ignore = ignore.filter((r) => !/^version-update:semver-major$/.test(`${r["update-types"]}`));
  }
  const directories = u.directories ?? [u.directory];
  return { ecosystem: u["package-ecosystem"], directories, groups, ignore };
});

const ECOSYSTEM = { npm_and_yarn: "npm", github_actions: "github-actions", sbt: "sbt" };
function blockOf(branch) {
  const [eco, dir] = branch.split("/");
  const directory = eco === "sbt" ? "/backend" : "/" + (/^(frontend|helio-mcp)$/.test(dir) ? dir : "");
  const block = blocks.find(
    (b) => b.ecosystem === ECOSYSTEM[eco] && b.directories.includes(directory),
  );
  return { block, directory };
}

const matches = (g, dep) => {
  if ((g["exclude-patterns"] ?? []).some((p) => matchesPattern(p, dep.name))) return false;
  if (g.patterns) return g.patterns.some((p) => matchesPattern(p, dep.name));
  return g["dependency-type"] === dep.type;
};
// Dependabot prefers the more specific of two matching groups.
const specificity = (g, name) => {
  if (!g.patterns) return 500;
  const hits = g.patterns.filter((p) => matchesPattern(p, name));
  return Math.max(...hits.map((p) => (p === name ? 1000 : p === "*" ? 1 : 98)));
};
const allows = (g, dep) => !g["update-types"] || g["update-types"].includes(dep.level);

function ignored(block, dep) {
  return block.ignore.some((rule) => {
    if (!matchesPattern(rule["dependency-name"], dep.name)) return false;
    const types = rule["update-types"];
    if (types) return types.includes(`version-update:semver-${dep.level}`);
    const floor = />=\s*([\d.]+)/.exec(`${rule.versions}`)?.[1];
    return dep.version.localeCompare(floor, "en", { numeric: true }) >= 0;
  });
}

// week -> block -> "name directory" -> the latest sight of that update
const seen = new Map();
let securityPrs = 0;
for (const pr of prs) {
  if (pr.deps.some((d) => d[2] === "security")) {
    securityPrs++;
    continue;
  }
  const { block, directory } = blockOf(pr.branch);
  for (const [name, version, level, type] of pr.deps) {
    const week = seen.get(weekOf(pr.created)) ?? new Map();
    seen.set(weekOf(pr.created), week);
    const updates = week.get(block) ?? new Map();
    week.set(block, updates);
    updates.set(`${name} ${directory}`, {
      name,
      directory,
      version,
      level,
      type,
      merged: pr.state === "MERGED",
      at: pr.created,
    });
  }
}

const open = new Map(); // PR key -> the names of the PR that is still open
const totals = {
  inPlace: 0,
  upper: 0,
  withPatchMinor: 0,
  updates: 0,
  updatesInSbtBundle: 0,
  dropped: 0,
  blocked: 0,
  greenPrs: 0,
  majorPrs: 0,
};
const byKind = new Map();

function emit(key, items, inWindow, redBundle) {
  const names = [...new Set(items.map((i) => i.name))].sort().join();
  const fresh = open.get(key) !== names;
  // A PR stays open when a major in it never merged, or it is the sbt bundle.
  const red = redBundle || items.some((i) => i.level === "major" && !i.merged);
  if (red) open.set(key, names);
  else open.delete(key);
  if (!inWindow) return;
  totals.upper++;
  const patchMinor = items.filter((i) => i.level !== "major").length;
  totals.updates += patchMinor;
  if (redBundle) totals.updatesInSbtBundle += patchMinor;
  if (!fresh) return;
  totals.inPlace++;
  if (patchMinor > 0) totals.withPatchMinor++;
  byKind.set(key, (byKind.get(key) ?? 0) + 1);
  if (redBundle || /upload-artifact/.test(names)) return;
  if (items.some((i) => i.level === "major")) totals.majorPrs++;
  else totals.greenPrs++;
}

for (const weekNumber of [...seen.keys()].sort((a, b) => a - b)) {
  for (const [block, updates] of seen.get(weekNumber)) {
    const inWindow = [...updates.values()].some((u) => u.at.slice(0, 10) >= from);
    const items = [...updates.values()].filter((dep) => {
      if (!ignored(block, dep)) return true;
      if (inWindow) totals.dropped++;
      return false;
    });
    const id = blocks.indexOf(block);
    const keyOf = (g) => `${id}:${block.ecosystem}:${g.name}`;
    // Equally specific groups all keep the name; update-types then decides.
    const assigned = (g, dep) =>
      matches(g, dep) &&
      block.groups.every(
        (o) => !matches(o, dep) || specificity(o, dep.name) <= specificity(g, dep.name),
      );
    // Groups with an open PR go first and take every name they match, whatever the level.
    const isOpen = (g) => open.has(keyOf(g));
    const order = [...block.groups.filter(isOpen), ...block.groups.filter((g) => !isOpen(g))];
    const handled = new Set();
    const included = new Set();
    for (const g of order) {
      const wasOpen = isOpen(g);
      const mine = items.filter(
        (d) => !handled.has(d.name) && (wasOpen ? matches(g, d) : assigned(g, d)),
      );
      const content = mine.filter((d) => allows(g, d));
      for (const d of wasOpen ? mine : content) handled.add(d.name);
      if (content.length === 0) continue;
      for (const d of content) included.add(d);
      const sbtBundle = block.ecosystem === "sbt" && g.name === "sbt-minor-patch";
      emit(keyOf(g), content, inWindow, sbtBundle);
    }
    for (const d of items) {
      if (included.has(d)) continue;
      if (handled.has(d.name)) {
        if (inWindow && d.level !== "major") totals.blocked++;
        continue;
      }
      emit(`${id}:${block.ecosystem}:one ${d.name} ${d.directory}`, [d], inWindow, false);
    }
  }
}

const rate = (n) => (n / WEEKS).toFixed(1);
const versionPrs = prs.filter((p) => !p.deps.some((d) => d[2] === "security"));
const actual = versionPrs.filter((p) => p.created.slice(0, 10) >= from);
const actualRuns = actual.reduce((sum, p) => sum + p.ciRuns, 0);
const has = (re) => blocks.some((b) => b.groups.some((g) => re.test(g.name)));
const flat =
  (has(/^sbt-minor-patch$/) ? RUNS_RED_BUNDLE_WEEK : 0) +
  (has(/^github-actions/) ? RUNS_UPLOAD_ARTIFACT_WEEK : 0);
const estimate =
  (totals.greenPrs * RUNS_GREEN_PR + totals.majorPrs * RUNS_MAJOR_PR) / WEEKS + flat;

console.log(`config ${basename(configPath)}${majorGroup ? " + a major group" : ""}`);
console.log(`window ${from} to 2026-12-27, ${WEEKS.toFixed(1)} weeks`);
console.log(
  `history: ${actual.length} version PRs (${rate(actual.length)}/week), ${actualRuns} CI runs (${rate(actualRuns)}/week); ${securityPrs} security PRs left out`,
);
console.log(`model, a week:`);
console.log(`  version PRs, open bundle updated in place: ${rate(totals.inPlace)}`);
console.log(`  version PRs, upper bound (new PR per weekly change): ${rate(totals.upper)}`);
console.log(`  PRs that carry a patch or minor (in place): ${rate(totals.withPatchMinor)}`);
console.log(`  patch/minor updates that arrive in a PR: ${rate(totals.updates)}`);
console.log(`    of which in the sbt bundle, expected red: ${rate(totals.updatesInSbtBundle)}`);
console.log(`  patch/minor updates blocked by an open group PR: ${rate(totals.blocked)}`);
console.log(`  updates dropped by ignore rules: ${rate(totals.dropped)}`);
console.log(
  `  CI runs, estimate: ${estimate.toFixed(1)} (${flat.toFixed(1)} of it for PRs that stay open)`,
);
console.log(`PRs by group over the window (in place):`);
const kinds = new Map();
for (const [key, n] of byKind) {
  const [, ecosystem, group] = key.split(":");
  const kind = `${ecosystem} ${group.startsWith("one ") ? "single" : group}`;
  kinds.set(kind, (kinds.get(kind) ?? 0) + n);
}
for (const [kind, n] of [...kinds].sort()) console.log(`  ${kind}: ${n}`);
