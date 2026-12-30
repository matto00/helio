#!/usr/bin/env node
// HEL-2334 D15: what a pull request's CI costs, by kind of branch. Reads GitHub through `gh` (reads only).
//   node scripts/ci-pr-cost.mjs --since 2026-12-28 [--until <date>]    every green PR run of ci.yml in that time
//   node scripts/ci-pr-cost.mjs --runs <id,id,...>                     exactly these runs
// A check is a job of the run that was not skipped; runner minutes are those jobs' own running time added up (the
// latest attempt of each job). Both are medians over runs.
import { execFileSync } from "node:child_process";
import { realpathSync } from "node:fs";
import { pathToFileURL } from "node:url";
import { classifyBranch, fullTestReason } from "./ci-select/branch.mjs";
import { median } from "./e2e-shard/partition.mjs";

const gh = (path) =>
  JSON.parse(
    execFileSync("gh", ["api", `repos/{owner}/{repo}/${path}`], {
      encoding: "utf8",
      timeout: 60000,
      maxBuffer: 1 << 27,
    }),
  );

export function kindOf(branch) {
  try {
    return classifyBranch(branch).kind;
  } catch {
    return "bad name";
  }
}

export function runCost(jobs) {
  const ran = jobs.filter((j) => j.conclusion !== "skipped" && j.started_at && j.completed_at);
  const minutes = (j) => Math.max(0, Date.parse(j.completed_at) - Date.parse(j.started_at)) / 60000;
  return {
    checks: ran.length,
    minutes: ran.reduce((sum, j) => sum + minutes(j), 0),
    browser: ran.filter((j) => /^e2e/.test(j.name)).reduce((sum, j) => sum + minutes(j), 0),
  };
}

/** `runs` are {branch, checks, minutes, browser}; one row per kind, then all of them. */
export function summarize(runs) {
  const row = (kind, list) => ({
    kind,
    prs: new Set(list.map((r) => r.branch)).size,
    runs: list.length,
    checks: median(list.map((r) => r.checks)),
    minutes: Math.round(median(list.map((r) => r.minutes))),
    browser: Math.round(median(list.map((r) => r.browser))),
  });
  const kinds = [...new Set(runs.map((r) => kindOf(r.branch)))].sort();
  return [
    ...kinds.map((kind) =>
      row(
        kind,
        runs.filter((r) => kindOf(r.branch) === kind),
      ),
    ),
    row("all", runs),
  ];
}

function greenRuns({ since, until }) {
  const found = [];
  const created = until ? `${since}..${until}` : `>=${since}`;
  for (let page = 1; page <= 10; page += 1) {
    const body = gh(
      `actions/workflows/ci.yml/runs?event=pull_request&status=success&created=${encodeURIComponent(created)}&per_page=100&page=${page}`,
    );
    found.push(...body.workflow_runs);
    if (body.total_count > 1000) throw new Error("more than 1000 runs: give a shorter time");
    if (body.workflow_runs.length < 100) break;
  }
  return found;
}

function measured(run) {
  const body = gh(`actions/runs/${run.id}/jobs?filter=latest&per_page=100`);
  if (body.total_count > body.jobs.length) throw new Error(`run ${run.id}: more than 100 jobs`);
  return { id: run.id, branch: run.head_branch, ...runCost(body.jobs) };
}

/** The reason in the description of each full-test pull request. */
function reasons(branches, owner) {
  return branches.flatMap((branch) =>
    gh(`pulls?head=${encodeURIComponent(`${owner}:${branch}`)}&state=all&per_page=100`).map(
      (pr) => `#${pr.number} ${branch}: ${fullTestReason(pr.body) ?? "(no reason)"}`,
    ),
  );
}

function main(args) {
  const options = {};
  for (let i = 0; i < args.length; i += 2) options[args[i].replace(/^--/, "")] = args[i + 1];
  if (!options.since && !options.runs) throw new Error("usage: --since <date> | --runs <id,...>");
  const list = options.runs
    ? options.runs.split(",").map((id) => gh(`actions/runs/${id}`))
    : greenRuns(options);
  if (list.length === 0) throw new Error("no green pull request run found");
  const runs = list.map(measured);
  const asked = options.runs ? `runs ${options.runs}` : `green PR runs since ${options.since}`;
  console.log(`CI cost per pull request run: ${asked}\n`);
  console.log("kind       PRs  runs  checks  runner minutes  of which browser jobs");
  for (const r of summarize(runs))
    console.log(
      `${r.kind.padEnd(9)} ${String(r.prs).padStart(4)} ${String(r.runs).padStart(5)} ${String(r.checks).padStart(7)} ${String(r.minutes).padStart(15)} ${String(r.browser).padStart(22)}`,
    );
  const full = [...new Set(runs.map((r) => r.branch).filter((b) => kindOf(b) === "full-test"))];
  const owner = list[0].head_repository.owner.login;
  console.log("\nfull-test reasons:");
  console.log(full.length ? reasons(full, owner).join("\n") : "(no full-test pull request)");
  console.log(`\nrun ids: ${runs.map((r) => r.id).join(",")}`);
}

if (process.argv[1] && import.meta.url === pathToFileURL(realpathSync(process.argv[1])).href) {
  try {
    main(process.argv.slice(2));
  } catch (e) {
    console.error(`ci-pr-cost: ${e.message}`);
    process.exit(1);
  }
}
