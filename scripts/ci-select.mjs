#!/usr/bin/env node
// HEL-2334: which suites does this CI run need (docs/ci-suites.md)?
//   node scripts/ci-select.mjs select        CI: write the outputs of the `select` job; values come from the environment
//   node scripts/ci-select.mjs plan --branch <name> --files <file, one path per line> [--label <l>]... [--body <file>]
//   node scripts/ci-select.mjs check-areas   every browser test file has one area (e2e/areas.tsv)
// Runs without `npm ci`: no package may be imported.
import { appendFileSync, readFileSync } from "node:fs";
import { fileURLToPath } from "node:url";
import { createClient } from "./ci-main-reuse/github.mjs";
import { AREAS_FILE, isSpec, listProblems } from "./ci-select/areas.mjs";
import { browserTables, changedFiles, pullRequest, workingTree } from "./ci-select/inputs.mjs";
import { select } from "./ci-select/plan.mjs";

const ROOT = fileURLToPath(new URL("../", import.meta.url));
const env = process.env;

async function selectForRun() {
  if (env.CI_EVENT_NAME === "push") return select({ event: "push" });
  const tree = workingTree(ROOT);
  const client = createClient({ token: env.GH_TOKEN, repository: env.CI_REPOSITORY });
  return select({
    event: env.CI_EVENT_NAME,
    branch: env.CI_HEAD_REF,
    changed: changedFiles(env.CI_SELECT_REPO ?? ROOT),
    ...(await pullRequest(client, env.CI_PR_NUMBER)),
    tree,
    ...browserTables(tree),
  });
}

const lines = (out) =>
  Object.entries(out)
    .map(([key, value]) => `${key}=${value}\n`)
    .join("");

function options(args) {
  const found = { label: [] };
  for (let i = 0; i < args.length; i += 2) {
    const name = args[i].slice(2);
    if (!args[i].startsWith("--") || args[i + 1] === undefined)
      throw new Error(`bad argument ${args[i]}`);
    if (name === "label") found.label.push(args[i + 1]);
    else found[name] = args[i + 1];
  }
  return found;
}

function planLocally(args) {
  const { branch, files, label, body } = options(args);
  if (!branch || !files) throw new Error("usage: plan --branch <name> --files <file>");
  const tree = workingTree(ROOT);
  return select({
    event: "pull_request",
    branch,
    changed: readFileSync(files, "utf8").split("\n").filter(Boolean),
    labels: label,
    body: body ? readFileSync(body, "utf8") : "",
    tree,
    ...browserTables(tree),
  });
}

function checkAreas() {
  const tree = workingTree(ROOT);
  const specs = tree.files
    .filter(isSpec)
    .map((f) => f.slice("e2e/".length))
    .sort();
  const problems = listProblems(tree.read(AREAS_FILE), specs);
  for (const problem of problems) console.error(`check:e2e-areas: ${problem}`);
  if (problems.length === 0)
    console.log(`check:e2e-areas: ${specs.length} spec files, one area each`);
  return problems.length === 0;
}

const [command, ...rest] = process.argv.slice(2);
try {
  if (command === "select") {
    const out = await selectForRun();
    // Written once, at the end: a failed run leaves no output, so nothing downstream starts.
    if (env.GITHUB_OUTPUT) appendFileSync(env.GITHUB_OUTPUT, lines(out));
    const shown = { ...out, part_files: out.part_files && JSON.parse(out.part_files).join(" ") };
    console.log(lines(shown));
    if (env.GITHUB_STEP_SUMMARY)
      appendFileSync(env.GITHUB_STEP_SUMMARY, `\`\`\`\n${lines(shown)}\`\`\`\n`);
  } else if (command === "plan") process.stdout.write(lines(planLocally(rest)));
  else if (command === "check-areas") process.exitCode = checkAreas() ? 0 : 1;
  else throw new Error("usage: ci-select.mjs select|plan|check-areas");
} catch (e) {
  console.error(`::error title=ci-select::${String(e.message).replace(/\n/g, "%0A")}`);
  console.error(`ci-select: ${e.message}`);
  process.exit(1);
}
