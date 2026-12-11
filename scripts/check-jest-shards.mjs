#!/usr/bin/env node
// HEL-2076: proves the CI jest shards (the `frontend-jest` matrix in ci.yml) run every jest suite in exactly one shard.
//
// 1. Reads ci.yml (js-yaml, fails closed): the `frontend-jest` matrix `shard` list must be exactly [1..N] (N >= 2) and
//    the `npm test` step's HELIO_JEST_SHARD template `${{ matrix.shard }}/N` (same N) or
//    `${{ matrix.shard }}/${{ strategy.job-total }}`.
// 2. For every shard builds the `npm test` wrapper's OWN commands (scripts/run-jest-suites.cjs buildJestCommands),
//    appends `--listTests --json` and lists the files each would run, for the root and the frontend jest configuration,
//    plus the unsharded lists; asserts the union equals the full list and no file is in two shards.
// Fails on any error. Usage: node scripts/check-jest-shards.mjs [repoRoot]
import { readFileSync } from "node:fs";
import { createRequire } from "node:module";
import { dirname, join, relative, resolve } from "node:path";
import { spawnSync } from "node:child_process";
import { fileURLToPath } from "node:url";
import { load } from "js-yaml";

const JOB = "frontend-jest";
const VAR = "HELIO_JEST_SHARD";
const JOB_TOTAL = "${{ strategy.job-total }}";

/** Parse ci.yml text into {count, errors}. */
export function parseCiPlan(text) {
  const errors = [];
  let doc;
  try {
    doc = load(text);
  } catch (err) {
    return { count: 0, errors: [`ci.yml does not parse: ${err.message}`] };
  }
  const job = doc?.jobs?.[JOB];
  if (!job) return { count: 0, errors: [`ci.yml has no \`${JOB}\` job`] };
  const shards = job.strategy?.matrix?.shard;
  if (!Array.isArray(shards))
    return { count: 0, errors: [`${JOB} has no strategy.matrix.shard list`] };
  const count = shards.length;
  if (count < 2 || shards.some((s, i) => s !== i + 1)) {
    errors.push(
      `${JOB} matrix shard must be exactly [1..N] with N >= 2, got ${JSON.stringify(shards)}`,
    );
  }
  const step = (job.steps ?? []).find(
    (s) => typeof s?.run === "string" && s.run.trim() === "npm test",
  );
  const template = step?.env?.[VAR];
  if (typeof template !== "string") {
    errors.push(`${JOB} has no \`npm test\` step with env ${VAR}`);
  } else {
    const ok =
      template === `\${{ matrix.shard }}/${count}` ||
      template === `\${{ matrix.shard }}/${JOB_TOTAL}`;
    if (!ok) {
      errors.push(
        `${VAR} must be \`\${{ matrix.shard }}/${count}\` or \`\${{ matrix.shard }}/${JOB_TOTAL}\`, got ${JSON.stringify(template)}`,
      );
    }
  }
  return { count, errors };
}

/** Every command the wrapper builds for shard i/n must carry --shard=i/n. */
export function assertShardArgs(index, count, commands) {
  const want = `--shard=${index}/${count}`;
  if (commands.length !== 2)
    return [`shard ${index}/${count}: expected 2 commands, got ${commands.length}`];
  return commands.flatMap((c, k) =>
    c.args.includes(want)
      ? []
      : [`shard ${index}/${count}: command ${k + 1} (${c.cmd}) lacks ${want}`],
  );
}

/** full: string[]; shards: string[][] (index 0 = shard 1). Returns error strings. */
export function assertExactOnce(full, shards, label) {
  const errors = [];
  if (full.length === 0) errors.push(`${label}: the unsharded list is empty`);
  const owner = new Map();
  shards.forEach((files, i) => {
    if (files.length === 0 && full.length > 0) errors.push(`${label}: shard ${i + 1} is empty`);
    for (const f of files) {
      if (owner.has(f))
        errors.push(`${label}: ${f} is in shard ${owner.get(f)} and shard ${i + 1}`);
      else owner.set(f, i + 1);
    }
  });
  const fullSet = new Set(full);
  for (const f of full) if (!owner.has(f)) errors.push(`${label}: ${f} is in no shard`);
  for (const f of owner.keys())
    if (!fullSet.has(f))
      errors.push(`${label}: ${f} is in shard ${owner.get(f)} but not in the full list`);
  return errors;
}

function listFiles(root, { cmd, args }) {
  // The unsharded npm command has no `--`, so its extra flags would be npm's: add the separator for listing only.
  const sep = cmd === "npm" && !args.includes("--") ? ["--"] : [];
  const r = spawnSync(cmd, [...args, ...sep, "--listTests", "--json"], {
    cwd: root,
    env: { ...process.env, CI: "true" },
    encoding: "utf8",
    maxBuffer: 64 * 1024 * 1024,
  });
  if (r.status !== 0)
    throw new Error(`${cmd} ${args.join(" ")} --listTests failed (${r.status}): ${r.stderr}`);
  const line = r.stdout.split("\n").find((l) => l.startsWith("["));
  if (!line) throw new Error(`${cmd} ${args.join(" ")} --listTests printed no JSON array line`);
  return JSON.parse(line)
    .map((p) => relative(root, p))
    .sort();
}

function main() {
  const root = resolve(process.argv[2] ?? join(dirname(fileURLToPath(import.meta.url)), ".."));
  const { buildJestCommands } = createRequire(import.meta.url)("./run-jest-suites.cjs");
  const plan = parseCiPlan(readFileSync(join(root, ".github/workflows/ci.yml"), "utf8"));
  const errors = [...plan.errors];
  if (errors.length === 0) {
    const n = plan.count;
    const unsharded = buildJestCommands({}, []);
    const perShard = [];
    for (let i = 1; i <= n; i++) {
      const cmds = buildJestCommands({ [VAR]: `${i}/${n}` }, []);
      errors.push(...assertShardArgs(i, n, cmds));
      perShard.push(cmds);
    }
    if (errors.length === 0) {
      ["root", "frontend"].forEach((label, k) => {
        const full = listFiles(root, unsharded[k]);
        const shards = perShard.map((cmds) => listFiles(root, cmds[k]));
        errors.push(...assertExactOnce(full, shards, label));
        console.log(
          `${label}: ${full.length} suites, per shard ${shards.map((s) => s.length).join(" / ")}`,
        );
      });
    }
  }
  if (errors.length) {
    console.error(`check:jest-shards FAILED:\n- ${errors.join("\n- ")}`);
    process.exit(1);
  }
  console.log("check:jest-shards: every jest suite runs in exactly one shard");
}

if (process.argv[1] && resolve(process.argv[1]) === fileURLToPath(import.meta.url)) main();
