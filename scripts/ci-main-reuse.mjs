#!/usr/bin/env node
// Reusing a PR's CI result on main (HEL-2294, docs/ci-main-reuse.md). Values arrive through the environment only.
//   decide           answer for this push; writes reuse/pr/run_id to GITHUB_OUTPUT. Always exits 0.
//   probe [commit]   the same answer for an already merged commit, every rule evaluated. Always exits 0.
//   verdict          the ci-complete verdict over NEEDS_JSON; exits 1 when red.
// Static imports are node built-ins only, so that a failed `npm ci` still ends in a written reason.
import { appendFileSync, readFileSync } from "node:fs";

const env = process.env;
const append = (file, text) => {
  if (file) appendFileSync(file, text);
};
const summarize = (text) => append(env.GITHUB_STEP_SUMMARY, `${text}\n`);

async function setup() {
  const [{ decide }, { createClient }] = await Promise.all([
    import("./ci-main-reuse/decide.mjs"),
    import("./ci-main-reuse/github.mjs"),
  ]);
  const ciYaml = readFileSync(new URL("../.github/workflows/ci.yml", import.meta.url), "utf8");
  const client = createClient({ token: env.GH_TOKEN, repository: env.CI_REPOSITORY });
  return { decide, client, ciYaml };
}

async function runDecide() {
  let result = { reuse: false, reason: "not decided" };
  let access = "none";
  try {
    const { decide, client, ciYaml } = await setup();
    const input = {
      switchValue: env.HELIO_CI_REUSE,
      eventName: env.CI_EVENT_NAME,
      ref: env.CI_REF,
      forced: env.CI_FORCED,
      runAttempt: env.CI_RUN_ATTEMPT,
      before: env.CI_BEFORE,
      sha: env.CI_SHA,
      repository: env.CI_REPOSITORY,
      ciYaml,
    };
    result = await decide(input, client);
    access = client.access();
  } catch (e) {
    result = { reuse: false, reason: `doubt: ${String(e.message).replace(/\s+/g, " ")}` };
  }
  const answer = `${result.reuse ? "reuse" : "full"} -- ${result.reason}`;
  console.log(`reuse: access: ${access}`);
  console.log(`reuse: answer: ${answer}`);
  const ids = result.reuse ? `pr=${result.pr}\nrun_id=${result.runId}\n` : "";
  append(env.GITHUB_OUTPUT, `reuse=${result.reuse}\n${ids}`);
  summarize(`CI result reuse: ${answer} (access: ${access})`);
}

async function runProbe(commit) {
  try {
    const { decide, client, ciYaml } = await setup();
    if (!/^[0-9a-f]{40}$/.test(commit ?? "")) throw new Error("no full commit sha to probe");
    const parent = (await client.get(`git/commits/${commit}`))?.parents?.[0]?.sha;
    const input = {
      // The probe exercises the records, so the off switch is not applied to it.
      switchValue: "on",
      eventName: "push",
      ref: "refs/heads/main",
      forced: "false",
      runAttempt: "1",
      before: parent,
      sha: commit,
      repository: env.CI_REPOSITORY,
      ciYaml,
    };
    const result = await decide(input, client, { all: true });
    console.log(`reuse probe: commit ${commit}, first parent ${parent}`);
    console.log(`reuse probe: access: ${client.access()}`);
    for (const r of result.results) console.log(`reuse probe: ${r.id} ${r.reason ?? "holds"}`);
    const answer = `${result.reuse ? "reuse" : "full"} -- ${result.reason}`;
    console.log(`reuse probe: answer: ${answer}`);
    summarize(`CI result reuse probe: ${answer} (access: ${client.access()})`);
  } catch (e) {
    console.log(`reuse probe: answer: full -- doubt: ${String(e.message).replace(/\s+/g, " ")}`);
  }
}

async function runVerdict() {
  const { verdict } = await import("./ci-main-reuse/verdict.mjs");
  const result = verdict({
    needs: JSON.parse(env.NEEDS_JSON ?? ""),
    eventName: env.CI_EVENT_NAME,
    ref: env.CI_REF,
    repository: env.CI_REPOSITORY,
  });
  for (const problem of result.problems) console.error(`ci-complete: ${problem}`);
  console.log(`ci-complete: ${result.summary}`);
  if (result.ok && result.reused) console.log(`::notice title=CI result reused::${result.summary}`);
  summarize(result.summary);
  if (!result.ok) process.exitCode = 1;
}

const [command, argument] = process.argv.slice(2);
if (command === "decide") await runDecide();
else if (command === "probe") await runProbe(argument ?? env.CI_SHA);
else if (command === "verdict") await runVerdict();
else {
  console.error("usage: ci-main-reuse.mjs decide|probe [commit]|verdict");
  process.exit(2);
}
