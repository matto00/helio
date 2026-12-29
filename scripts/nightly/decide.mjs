#!/usr/bin/env node
// Should this nightly run test anything (HEL-2306)? A scheduled run skips only when ANOTHER nightly run for the same
// commit has a result or is still going. The clock plays no part. Any doubt runs the tests.
import { appendFileSync } from "node:fs";
import { pathToFileURL } from "node:url";
import { createClient } from "../ci-main-reuse/github.mjs";
import { commitResult, nightlyRuns } from "./results.mjs";

async function scheduleAnswer({ sha, runId, client }) {
  try {
    const others = (await nightlyRuns(client, { sha })).filter((r) => String(r.id) !== runId);
    const { state, run } = await commitResult(client, others);
    if (state === "none") return { run: true, reason: `no other nightly run tested ${sha}` };
    const what = state === "running" ? "is still going" : `has a ${state} result`;
    return { run: false, reason: `run ${run.id} for ${sha} ${what}` };
  } catch (e) {
    return { run: true, reason: `could not read the earlier runs: ${e.message}` };
  }
}

export async function decide({ event, sha, runId, client }) {
  const schedule = await scheduleAnswer({ sha, runId, client });
  if (event === "schedule") return { ...schedule, schedule };
  return { run: true, reason: `a ${event} run always tests`, schedule };
}

export async function main({ env = process.env, client, log = console.log } = {}) {
  client ??= createClient({
    token: env.GH_TOKEN,
    repository: env.GITHUB_REPOSITORY,
    timeoutMs: 20000,
    budgetMs: 180000,
  });
  const answer = await decide({
    event: env.GITHUB_EVENT_NAME,
    sha: env.GITHUB_SHA,
    runId: String(env.GITHUB_RUN_ID),
    client,
  });
  const lines = [
    `run=${answer.run}: ${answer.reason}`,
    `a scheduled run would answer run=${answer.schedule.run}: ${answer.schedule.reason}`,
    `access: ${client.access()}`,
  ];
  for (const line of lines) log(line);
  if (env.GITHUB_OUTPUT) appendFileSync(env.GITHUB_OUTPUT, `run=${answer.run}\n`);
  if (env.GITHUB_STEP_SUMMARY) appendFileSync(env.GITHUB_STEP_SUMMARY, `${lines.join("\n\n")}\n`);
}

if (process.argv[1] && import.meta.url === pathToFileURL(process.argv[1]).href) await main();
