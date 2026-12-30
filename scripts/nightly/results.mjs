// What is the nightly result of a run, and of a commit (HEL-2306)? One answer for decide.mjs and gather.mjs. No
// imports.
export const WORKFLOW_FILE = "e2e-slow.yml";
/** The workflow job whose conclusion IS the nightly result. The selftest pins e2e-slow.yml to this name. */
export const RESULT_JOB = "nightly-result";
/** Every job that runs browser tests, in ci.yml and in the nightly workflow, as GitHub lists it (HEL-2334). */
export const BROWSER_JOB =
  /^(e2e \(\d+\)|e2e-part \(\d+\)|e2e-sweep \(\d+\)|sweep \(\d+\)|e2e-prod-build)$/;
const EVENTS = ["schedule", "workflow_dispatch"];
const MAX_PAGES = 10;

/** Nightly runs on `main`, newest first: all of one commit, or one page of the newest. */
export async function nightlyRuns(client, { sha, page = 1 } = {}) {
  const found = [];
  for (let p = page; p <= (sha ? MAX_PAGES : page); p += 1) {
    const commit = sha ? `&head_sha=${sha}` : "";
    const body = await client.get(
      `actions/workflows/${WORKFLOW_FILE}/runs?branch=main${commit}&per_page=100&page=${p}`,
    );
    if (!Array.isArray(body?.workflow_runs)) throw new Error("unknown shape of the run list");
    found.push(...body.workflow_runs);
    if (body.workflow_runs.length < 100) break;
  }
  return found
    .filter((r) => EVENTS.includes(r.event) && r.head_branch === "main")
    .sort((a, b) => b.created_at.localeCompare(a.created_at));
}

/** The latest attempt's jobs of a run. */
export async function latestJobs(client, runId) {
  const body = await client.get(`actions/runs/${runId}/jobs?filter=latest&per_page=100`);
  if (!Array.isArray(body?.jobs)) throw new Error(`unknown shape of the jobs of run ${runId}`);
  return body.jobs;
}

/** `green`, `red`, `running` or `none`. */
export async function runResult(client, run) {
  const job = (await latestJobs(client, run.id)).find((j) => j.name === RESULT_JOB);
  if (job?.conclusion === "success") return "green";
  if (job?.conclusion === "failure") return "red";
  if (job?.conclusion) return "none";
  return run.status === "completed" ? "none" : "running";
}

/** The newest finished result wins, also over a newer run that is still going. `runs` as from nightlyRuns. */
export async function commitResult(client, runs) {
  let running;
  for (const run of runs) {
    const state = await runResult(client, run);
    if (state === "green" || state === "red") return { state, run };
    if (state === "running") running ??= run;
  }
  return running ? { state: "running", run: running } : { state: "none", run: null };
}
