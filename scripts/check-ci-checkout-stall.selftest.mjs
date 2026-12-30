#!/usr/bin/env node
// Self-test for scripts/check-ci-checkout-stall.mjs (HEL-2319): each rule broken once, then the runner's own
// git with each workflow's `env` against a loopback server that never answers.
//
// The live case passes on what git reports, never on how long it took: a busy machine makes it later, not red.
// Its only clock is a cap that kills a git which never gives up, and that is the failure.
//
// Usage: node check-ci-checkout-stall.selftest.mjs [--cap-seconds=N]

import { spawn } from "node:child_process";
import { mkdtempSync, readFileSync, rmSync } from "node:fs";
import { createServer } from "node:http";
import { tmpdir } from "node:os";
import { join, dirname } from "node:path";
import { fileURLToPath } from "node:url";
import {
  WORKFLOWS,
  LIMIT_KEY,
  TIME_KEY,
  checkFile,
  checkWorkflow,
  parseWorkflow,
  workflowPath,
} from "./check-ci-checkout-stall.mjs";

const root = join(dirname(fileURLToPath(import.meta.url)), "..");
const capArg = process.argv.find((a) => a.startsWith("--cap-seconds="));
const capSeconds = capArg ? Number(capArg.split("=")[1]) : 120;
if (!(capSeconds > 0)) throw new Error(`bad --cap-seconds: ${capArg}`);

let failures = 0;
function assert(cond, label) {
  if (cond) console.log(`ok   - ${label}`);
  else {
    failures++;
    console.error(`FAIL - ${label}`);
  }
}

const VALID = parseWorkflow(
  "fixture",
  `env:
  ${LIMIT_KEY}: 1000
  ${TIME_KEY}: 20
jobs:
  a:
    steps:
      - uses: actions/checkout@v7
      - run: npm test
  b:
    steps:
      - run: "true"
`,
).doc;

function expectError(label, breakIt, fragment) {
  const doc = structuredClone(VALID);
  breakIt(doc);
  const errors = checkWorkflow("fixture", doc);
  assert(
    errors.some((e) => e.includes(fragment)),
    `${label} (expects ${JSON.stringify(fragment)}; got ${JSON.stringify(errors)})`,
  );
}

assert(checkWorkflow("fixture", VALID).length === 0, "valid fixture passes");
expectError("no env", (d) => delete d.env, `env.${LIMIT_KEY}`);
expectError("limit too low", (d) => (d.env[LIMIT_KEY] = 99), `env.${LIMIT_KEY}`);
expectError("no time", (d) => delete d.env[TIME_KEY], `env.${TIME_KEY}`);
expectError("time too short", (d) => (d.env[TIME_KEY] = 9), `env.${TIME_KEY}`);
expectError("time too long", (d) => (d.env[TIME_KEY] = 61), `env.${TIME_KEY}`);
expectError("time not whole", (d) => (d.env[TIME_KEY] = 20.5), `env.${TIME_KEY}`);
expectError("job env override", (d) => (d.jobs.b.env = { [TIME_KEY]: 0 }), 'job "b" mentions');
expectError(
  "step env override",
  (d) => (d.jobs.a.steps[0].env = { [LIMIT_KEY]: 0 }),
  'job "a" mentions',
);
expectError(
  "run line override",
  (d) => (d.jobs.a.steps[1].run = `unset ${TIME_KEY}`),
  'job "a" mentions',
);
expectError("no checkout", (d) => d.jobs.a.steps.shift(), "no `actions/checkout@` step");
expectError("ssh checkout", (d) => (d.jobs.a.steps[0].with = { "ssh-key": "k" }), "`ssh-key`");
expectError("reusable call", (d) => (d.jobs.b = { uses: "./x.yml" }), 'job "b" calls a reusable');
expectError("steps not a list", (d) => (d.jobs.b.steps = "x"), "not a list");
expectError("no jobs", (d) => delete d.jobs, "no `jobs:` mapping");
assert(parseWorkflow("fixture", "jobs: [\n").error !== null, "broken YAML is an error");

for (const file of WORKFLOWS) {
  const errors = checkFile(root, file);
  assert(errors.length === 0, `real ${file} passes (got ${JSON.stringify(errors)})`);
}

/** Run `git ls-remote` against a server that accepts the request and never answers. */
async function gitAgainstSilentServer(workflowEnv) {
  const home = mkdtempSync(join(tmpdir(), "ci-checkout-stall-"));
  let requests = 0;
  const server = createServer(() => requests++);
  let child;
  let timer;
  let closed = false;
  // git's HTTP helper is a child of git and holds the same pipes, so the whole process group is ended.
  const killGroup = () => {
    try {
      process.kill(-child.pid, "SIGKILL");
    } catch (e) {
      if (e.code !== "ESRCH") throw e;
    }
  };
  try {
    await new Promise((resolve, reject) => {
      server.once("error", reject);
      server.listen(0, "127.0.0.1", resolve);
    });
    const url = `http://127.0.0.1:${server.address().port}/r.git`;
    // Built from nothing: no inherited GIT_* variable, user config or proxy can change the answer.
    child = spawn("git", ["ls-remote", url], {
      cwd: home,
      detached: true,
      stdio: ["ignore", "ignore", "pipe"],
      env: {
        ...workflowEnv,
        PATH: process.env.PATH,
        HOME: home,
        GIT_CONFIG_NOSYSTEM: "1",
        GIT_TERMINAL_PROMPT: "0",
      },
    });
    let stderr = "";
    let capped = false;
    child.stderr.on("data", (c) => (stderr += c));
    const code = await new Promise((resolve, reject) => {
      timer = setTimeout(() => {
        capped = true;
        killGroup();
      }, capSeconds * 1000);
      child.once("error", reject);
      child.once("close", (c) => {
        closed = true;
        resolve(c);
      });
    });
    return { code, stderr: stderr.trim(), capped, requests };
  } finally {
    clearTimeout(timer);
    if (child?.pid && !closed) killGroup();
    server.closeAllConnections();
    server.close();
    rmSync(home, { recursive: true, force: true });
  }
}

/** The workflow's `env` as git would get it, with a short time. A missing or misspelled key is never added. */
function liveEnv(file) {
  const { doc } = parseWorkflow(file, readFileSync(workflowPath(root, file), "utf8"));
  const env = Object.fromEntries(Object.entries(doc?.env ?? {}).map(([k, v]) => [k, String(v)]));
  if (Object.hasOwn(env, TIME_KEY)) env[TIME_KEY] = "1";
  return env;
}

await Promise.all(
  WORKFLOWS.map(async (file) => {
    const r = await gitAgainstSilentServer(liveEnv(file));
    // `requests` is only reported: it is counted in this process, which a busy machine may run after git gave up.
    const gaveUp = !r.capped && r.code > 0 && r.stderr.includes("Operation too slow");
    assert(
      gaveUp,
      `${file}: git ends a transfer from a silent server ` +
        `(exit ${r.code}, requests ${r.requests}${r.capped ? `, killed at the ${capSeconds} s cap` : ""}, ` +
        `stderr ${JSON.stringify(r.stderr)})`,
    );
  }),
);

if (failures > 0) {
  console.error(`\ncheck-ci-checkout-stall selftest: ${failures} failure(s)`);
  process.exit(1);
}
console.log("\ncheck-ci-checkout-stall selftest: all passed");
