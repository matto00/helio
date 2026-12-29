// Tests that failed and then passed on a rerun of the same commit, over 14 days of CI runs (HEL-2306). Read only.
// Anything that cannot be read completely throws: "no such tests" must never come from a gap.
import annotation from "./annotation.cjs";
import { WORKFLOW_FILE } from "./results.mjs";

const WORKFLOWS = ["ci.yml", WORKFLOW_FILE];
const BROWSER_JOB = /^(e2e \(\d+\)|e2e-prod-build|sweep \(\d+\))$/;
const FAILED = ["failure", "timed_out", "cancelled"];
const DAYS = 14;
// A job with more failed tests than this broke as a whole.
const WHOLE_JOB = 8;
const EVENTS_NEEDED = 2;
const AT_ONCE = 4;

export async function pool(items, size, fn) {
  const out = new Array(items.length);
  let next = 0;
  const worker = async () => {
    while (next < items.length) {
      const i = next++;
      out[i] = await fn(items[i]);
    }
  };
  await Promise.all(Array.from({ length: size }, worker));
  return out;
}

export async function paged(client, path, key) {
  const all = [];
  let total;
  for (let page = 1; ; page += 1) {
    const body = await client.get(`${path}per_page=100&page=${page}`);
    const list = key ? body?.[key] : body;
    if (!Array.isArray(list)) throw new Error(`unknown shape of ${path}`);
    if (body.total_count > 1000)
      throw new Error(`${path} has ${body.total_count} results; GitHub returns at most 1000`);
    total ??= body.total_count;
    all.push(...list);
    if (list.length < 100) break;
  }
  if (key !== "workflow_runs") return all;
  // A run list is newest first and changes while it is read. A new run pushes one onto the next page too, so each
  // id is kept once; a run that went away pulls one back onto a page already read, which leaves fewer than there were.
  const once = [...new Map(all.map((r) => [r.id, r])).values()];
  if (once.length < total)
    throw new Error(`${path} changed while it was read: ${once.length} of ${total} runs seen`);
  return once;
}

/** A run's events: one per failed test, from every job that failed and later passed. `attempts[n]` is one job list. */
export async function countRun(run, attempts, readAnnotations) {
  const passedLater = (name, attempt) =>
    attempts
      .slice(attempt + 1)
      .some((jobs) => jobs.some((j) => j.name === name && j.conclusion === "success"));
  const failedJobs = new Map();
  attempts.forEach((jobs, attempt) => {
    for (const job of jobs) {
      if (!BROWSER_JOB.test(job.name) || !FAILED.includes(job.conclusion)) continue;
      // An attempt lists the jobs it did not run again too, with their old times.
      const key = `${job.name} ${job.started_at}`;
      if (!failedJobs.has(key) && passedLater(job.name, attempt)) failedJobs.set(key, job);
    }
  });
  const events = new Map();
  const broken = [];
  const unnamed = [];
  for (const job of failedJobs.values()) {
    const record = { runId: run.id, job: job.name };
    // A cancelled job never reached the reporter.
    const read = job.conclusion === "cancelled" ? null : await readAnnotations(job);
    if (!read || read.failed === 0) unnamed.push(record);
    else if (read.failed > WHOLE_JOB) broken.push({ ...record, failed: read.failed });
    else
      for (const { file, title } of read.tests) {
        const key = `${file}\n${title}`;
        if (!events.has(key))
          events.set(key, {
            file,
            title,
            event: { runId: run.id, sha: run.head_sha, job: job.name, at: job.completed_at },
          });
      }
  }
  return { events: [...events.values()], broken, unnamed };
}

/** Findings (two or more runs), most events first. */
export function summarize(perRun, repository) {
  const tests = new Map();
  for (const { events } of perRun)
    for (const { file, title, event } of events) {
      const key = `${file}\n${title}`;
      if (!tests.has(key)) tests.set(key, { file, title, events: [] });
      const runUrl = `https://github.com/${repository}/actions/runs/${event.runId}`;
      tests.get(key).events.push({ ...event, runUrl });
    }
  const findings = [...tests.values()].filter((t) => t.events.length >= EVENTS_NEEDED);
  for (const t of findings) t.events.sort((a, b) => a.at.localeCompare(b.at));
  findings.sort(
    (a, b) =>
      b.events.length - a.events.length || b.events.at(-1).at.localeCompare(a.events.at(-1).at),
  );
  return {
    findings,
    once: tests.size - findings.length,
    broken: perRun.flatMap((r) => r.broken),
    unnamed: perRun.flatMap((r) => r.unnamed),
  };
}

function checkRun(run) {
  if (!Number.isInteger(run?.id) || !Number.isInteger(run.run_attempt) || !run.head_sha)
    throw new Error(`unknown shape of run ${run?.id}`);
}

export async function findFlaky({ client, repository, now = new Date() }) {
  const since = new Date(now.getTime() - DAYS * 86400000).toISOString().slice(0, 19) + "Z";
  const lists = await pool(WORKFLOWS, AT_ONCE, (file) =>
    paged(
      client,
      `actions/workflows/${file}/runs?created=${encodeURIComponent(`>=${since}`)}&`,
      "workflow_runs",
    ),
  );
  const runs = lists.flat();
  runs.forEach(checkRun);
  // A fork's run can write any annotation, so only this repository's own branches count.
  const rerun = runs.filter(
    (r) => r.run_attempt > 1 && r.head_repository?.full_name === repository,
  );
  let jobReads = 0;
  let annotationReads = 0;
  const perRun = await pool(rerun, AT_ONCE, async (run) => {
    const attempts = [];
    for (let n = 1; n <= run.run_attempt; n += 1) {
      jobReads += 1;
      attempts.push(await paged(client, `actions/runs/${run.id}/attempts/${n}/jobs?`, "jobs"));
    }
    return countRun(run, attempts, async (job) => {
      annotationReads += 1;
      const list = await paged(client, `check-runs/${job.id}/annotations?`);
      try {
        return annotation.parseAnnotations(list);
      } catch (e) {
        throw new Error(`run ${run.id}, job ${job.id}: unreadable annotation (${e.message})`);
      }
    });
  });
  return {
    ...summarize(perRun, repository),
    stats: { runs: runs.length, rerun: rerun.length, jobReads, annotationReads },
  };
}
