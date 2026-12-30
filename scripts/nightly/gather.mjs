#!/usr/bin/env node
// Writes what the ticket step needs (HEL-2306): `gather.mjs red` -> red.json, `gather.mjs flaky` -> flaky.json, into
// NIGHTLY_OUT. Reads GitHub only; it holds no Linear key.
import { appendFileSync, mkdirSync, writeFileSync } from "node:fs";
import { join } from "node:path";
import { pathToFileURL } from "node:url";
import { createClient } from "../ci-main-reuse/github.mjs";
import annotation from "./annotation.cjs";
import { findFlaky, paged } from "./flaky.mjs";
import {
  BROWSER_JOB,
  commitResult,
  latestJobs,
  nightlyRuns,
  RESULT_JOB,
  runResult,
} from "./results.mjs";

const COMMITS_SHOWN = 40;
const GREEN_PAGES = 3;
/** Time each step may spend reading GitHub. The job's `timeout-minutes` in e2e-slow.yml is above their sum. */
export const BUDGET_MS = { red: 180000, flaky: 600000 };

/** The run to report: this one when it is red; on a skipped night the commit's red run; else none. */
async function redRun(client, runId) {
  const run = await client.get(`actions/runs/${runId}`);
  const jobs = await latestJobs(client, runId);
  const result = jobs.find((j) => j.name === RESULT_JOB)?.conclusion;
  if (result === "failure") return { run, jobs };
  if (result !== "skipped") return null;
  const others = (await nightlyRuns(client, { sha: run.head_sha })).filter(
    (r) => String(r.id) !== runId,
  );
  const found = await commitResult(client, others);
  if (found.state !== "red") return null;
  return { run: found.run, jobs: await latestJobs(client, found.run.id) };
}

async function failedTests(client, jobs) {
  const tests = new Map();
  const unnamed = [];
  let failed = 0;
  const legs = jobs.filter((j) => BROWSER_JOB.test(j.name) && j.conclusion !== "success");
  for (const job of legs) {
    const read = annotation.parseAnnotations(
      await paged(client, `check-runs/${job.id}/annotations?`),
    );
    if (!read || read.failed === 0) {
      unnamed.push(job.name);
      continue;
    }
    failed += read.failed;
    for (const t of read.tests) tests.set(`${t.file}\n${t.title}`, t);
  }
  return { tests: [...tests.values()], failed, unnamed };
}

async function lastGreen(client, red) {
  for (let page = 1; page <= GREEN_PAGES; page += 1) {
    const runs = await nightlyRuns(client, { page });
    for (const run of runs) {
      if (run.id === red.id || run.created_at >= red.created_at) continue;
      if ((await runResult(client, run)) === "green") return run;
    }
    if (runs.length === 0) return null;
  }
  return null;
}

/** The newest 40 commits of `green...sha`; GitHub lists them oldest first. */
async function commitsSince(client, green, sha) {
  if (green === sha) return { commits: [], commitsMore: 0 };
  const page = (n) => client.get(`compare/${green}...${sha}?per_page=100&page=${n}`);
  const first = await page(1);
  const total = first.total_commits;
  if (!Number.isInteger(total) || !Array.isArray(first.commits))
    throw new Error("unknown shape of a comparison");
  const last = Math.max(1, Math.ceil(total / 100));
  let commits = first.commits;
  if (last > 1) {
    const before = last === 2 ? first.commits : (await page(last - 1)).commits;
    commits = [...before, ...(await page(last)).commits];
  }
  const newest = commits.slice(-COMMITS_SHOWN).reverse();
  return {
    commits: newest.map((c) => ({ sha: c.sha, subject: c.commit.message.split("\n")[0] })),
    commitsMore: total - newest.length,
  };
}

export async function gatherRed({ client, repository, runId, onPartial = () => {} }) {
  const found = await redRun(client, runId);
  if (!found) return null;
  const { run, jobs } = found;
  const link = (id) => `https://github.com/${repository}/actions/runs/${id}`;
  const red = {
    runId: run.id,
    runUrl: link(run.id),
    night: run.created_at.slice(0, 10),
    sha: run.head_sha,
    detailsMissing: true,
  };
  // Written first: if a later read fails, the ticket still names the right run and night.
  onPartial(red);
  const tests = await failedTests(client, jobs);
  const green = await lastGreen(client, run);
  const since = green
    ? await commitsSince(client, green.head_sha, run.head_sha)
    : { commits: [], commitsMore: 0 };
  return {
    ...red,
    detailsMissing: false,
    ...tests,
    lastGreen: green ? { sha: green.head_sha, runUrl: link(green.id) } : null,
    ...since,
    compareUrl: green
      ? `https://github.com/${repository}/compare/${green.head_sha}...${run.head_sha}`
      : null,
  };
}

export async function main({ mode, env = process.env, client, log = console.log }) {
  if (mode !== "red" && mode !== "flaky") throw new Error("usage: gather.mjs red|flaky");
  client ??= createClient({
    token: env.GH_TOKEN,
    repository: env.GITHUB_REPOSITORY,
    timeoutMs: 20000,
    budgetMs: BUDGET_MS[mode],
  });
  const dir = env.NIGHTLY_OUT || "nightly-out";
  mkdirSync(dir, { recursive: true });
  const write = (data) => writeFileSync(join(dir, `${mode}.json`), JSON.stringify(data, null, 1));
  const say = (line) => {
    log(line);
    if (env.GITHUB_STEP_SUMMARY) appendFileSync(env.GITHUB_STEP_SUMMARY, `${line}\n\n`);
  };
  if (mode === "red") {
    const red = await gatherRed({
      client,
      repository: env.GITHUB_REPOSITORY,
      runId: String(env.GITHUB_RUN_ID),
      onPartial: (partial) => write({ red: partial }),
    });
    write({ red });
    say(
      red
        ? `red: run ${red.runId}, ${red.failed} failed test(s), ${red.unnamed.length} job(s) without a name; access: ${client.access()}`
        : `red: nothing to report; access: ${client.access()}`,
    );
    return;
  }
  const found = await findFlaky({ client, repository: env.GITHUB_REPOSITORY });
  write(found);
  const { stats } = found;
  say(
    `flaky: ${stats.runs} runs, ${stats.rerun} rerun, ${stats.jobReads} job lists, ${stats.annotationReads} annotation reads; ` +
      `${found.findings.length} finding(s), ${found.once} seen once, ${found.broken.length} broken job(s), ` +
      `${found.unnamed.length} without a name; access: ${client.access()}`,
  );
}

if (process.argv[1] && import.meta.url === pathToFileURL(process.argv[1]).href)
  await main({ mode: process.argv[2] });
