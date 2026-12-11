#!/usr/bin/env node
// HEL-2076: the `npm test` script. Runs the root jest suite and then the frontend jest suite.
//
// Unset/empty HELIO_JEST_SHARD (every local path): exactly what `jest && npm --prefix frontend test` ran before --
// root `jest` with no arguments, then `npm --prefix frontend test` with any extra arguments and no `--` (so they are
// npm flags and never reach jest). HELIO_JEST_SHARD=<i>/<n> (CI only): both suites get `--shard=<i>/<n>`; extra
// arguments are rejected. Jest reads `shard` from argv only, so it must arrive as a CLI argument.
//
// CommonJS on purpose: root jest cannot load `.mjs` without --experimental-vm-modules, and this has a root unit test.
// Paths come from __dirname, never cwd.
const path = require("node:path");
const { spawnSync } = require("node:child_process");

const ROOT = path.resolve(__dirname, "..");
const VAR = "HELIO_JEST_SHARD";

// HEL-2086: resolve jest like Node does, starting at the repo root (never cwd), so a nested worktree with no
// node_modules of its own finds its ancestor checkout's jest. Run through process.execPath: no .bin shim needed.
function defaultResolveJest() {
  return require.resolve("jest/bin/jest", { paths: [ROOT] });
}

/** null when unset/empty; {index, count} for a valid `<i>/<n>`; throws (naming the variable) otherwise. */
function parseShardEnv(value) {
  if (value === undefined || value === "") return null;
  const m = /^([1-9]\d*)\/([1-9]\d*)$/.exec(value);
  const index = m ? Number(m[1]) : 0;
  const count = m ? Number(m[2]) : 0;
  if (!m || index < 1 || index > count) {
    throw new Error(`${VAR} must be "<i>/<n>" with 1 <= i <= n, got ${JSON.stringify(value)}`);
  }
  return { index, count };
}

/** The two commands `npm test` runs, in order: [{cmd, args}, {cmd, args}]. */
function buildJestCommands(env, extraArgs, resolveJest = defaultResolveJest) {
  const shard = parseShardEnv(env[VAR]);
  if (!shard) {
    return [
      { cmd: process.execPath, args: [resolveJest()] },
      { cmd: "npm", args: ["--prefix", "frontend", "test", ...extraArgs] },
    ];
  }
  if (extraArgs.length > 0) {
    throw new Error(
      `${VAR} is set; extra arguments (${extraArgs.join(" ")}) are not supported with a shard`,
    );
  }
  const arg = `--shard=${shard.index}/${shard.count}`;
  return [
    { cmd: process.execPath, args: [resolveJest(), arg] },
    { cmd: "npm", args: ["--prefix", "frontend", "test", "--", arg] },
  ];
}

/** Runs both suites; stops at the first failure; returns the exit code (a signal or spawn error is 1, never 0). */
function runSuites({
  env = process.env,
  extraArgs = [],
  spawn = spawnSync,
  log = console.error,
  resolveJest = defaultResolveJest,
} = {}) {
  let resolveFailed = false;
  const guardedResolve = () => {
    try {
      return resolveJest();
    } catch (err) {
      resolveFailed = true;
      throw new Error(`cannot find jest from ${ROOT} upward: ${err.message}`);
    }
  };
  let commands;
  try {
    commands = buildJestCommands(env, extraArgs, guardedResolve);
  } catch (err) {
    log(err.message);
    return resolveFailed ? 1 : 2;
  }
  for (const { cmd, args } of commands) {
    const result = spawn(cmd, args, { cwd: ROOT, env, stdio: "inherit" });
    if (result.error) {
      log(`failed to run ${cmd}: ${result.error.message}`);
      return 1;
    }
    if (result.status === null || result.status === undefined) return 1;
    if (result.status !== 0) return result.status;
  }
  return 0;
}

module.exports = { parseShardEnv, buildJestCommands, runSuites };

if (require.main === module) {
  process.exit(runSuites({ extraArgs: process.argv.slice(2) }));
}
