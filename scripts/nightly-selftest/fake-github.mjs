// A fake GitHub on port 0, reached through the real client of scripts/ci-main-reuse/github.mjs.
import { createServer } from "node:http";
import { load } from "./subject.mjs";

export const REPO = "matto00/helio";
export const SHA = "a".repeat(40);
export const OLD = "b".repeat(40);

export function job(id, name, conclusion, extra = {}) {
  return {
    id,
    name,
    conclusion,
    status: conclusion === null ? "in_progress" : "completed",
    started_at: `2026-12-28T0${id % 10}:00:00Z`,
    completed_at: `2026-12-28T0${id % 10}:30:00Z`,
    ...extra,
  };
}

/** A workflow run; `attempts` is one job list per attempt. */
export function run(id, attempts, extra = {}) {
  return {
    id,
    workflow: "e2e-slow.yml",
    head_sha: SHA,
    head_branch: "main",
    event: "schedule",
    status: "completed",
    created_at: "2026-12-28T03:37:00Z",
    run_attempt: attempts.length,
    head_repository: { full_name: REPO },
    attempts,
    ...extra,
  };
}

export const annotation = (tests, failed = tests.length) => ({
  title: "helio-e2e-failed",
  annotation_level: "failure",
  message: JSON.stringify({ failed, tests }),
});

const publicRun = (run) => ({
  ...run,
  attempts: undefined,
  workflow: undefined,
  path: run.workflow,
});

function answer(data, url) {
  // `before(url, runs)` may change the runs between two requests, as GitHub's lists change while they are paged.
  data.before?.(url, data.runs);
  const { runs = [], annotations = {}, compare = {}, broken, anyBranch } = data;
  const path = url.pathname.replace(`/repos/${REPO}/`, "");
  const page = Number(url.searchParams.get("page") || 1);
  const per = Number(url.searchParams.get("per_page") || 30);
  const slice = (list) => list.slice((page - 1) * per, page * per);
  if (broken?.test(path)) return [500, {}];
  let m;
  if ((m = /^actions\/workflows\/([^/]+)\/runs$/.exec(path))) {
    const sha = url.searchParams.get("head_sha");
    // `anyBranch`: an API that ignored the filter, so the rule in results.mjs has to hold by itself.
    const branch = anyBranch ? null : url.searchParams.get("branch");
    const since = url.searchParams.get("created")?.slice(2);
    const list = runs
      .filter((r) => r.workflow === m[1])
      .filter((r) => (!sha || r.head_sha === sha) && (!branch || r.head_branch === branch))
      .filter((r) => !since || r.created_at >= since)
      .sort((a, b) => b.created_at.localeCompare(a.created_at));
    return [200, { total_count: list.length, workflow_runs: slice(list).map(publicRun) }];
  }
  if ((m = /^actions\/runs\/(\d+)(\/attempts\/(\d+))?(\/jobs)?$/.exec(path))) {
    const found = runs.find((r) => String(r.id) === m[1]);
    if (!found) return [404, {}];
    if (!m[4]) return [200, publicRun(found)];
    const jobs = found.attempts[(m[3] ? Number(m[3]) : found.attempts.length) - 1];
    return [200, { total_count: jobs.length, jobs: slice(jobs) }];
  }
  if ((m = /^check-runs\/(\d+)\/annotations$/.exec(path)))
    return [200, slice(annotations[m[1]] ?? [])];
  if ((m = /^compare\/(.+)$/.exec(path)) && compare[m[1]]) {
    const all = compare[m[1]];
    return [200, { total_commits: all.length, commits: slice(all) }];
  }
  return [404, {}];
}

export const commit = (i, subject = `HEL-${i} change ${i}`) => ({
  sha: String(i).padStart(40, "0"),
  commit: { message: `${subject}\n\nbody` },
});

/** Starts the fake, hands `fn` a real client and the request log, then closes it. */
export async function withGitHub(data, fn) {
  const { createClient } = await load("scripts/ci-main-reuse/github.mjs");
  const requests = [];
  const server = createServer((req, res) => {
    const url = new URL(req.url, "http://localhost");
    requests.push(url.pathname + url.search);
    const [status, body] = answer(data, url);
    res.writeHead(status, { "content-type": "application/json" });
    res.end(JSON.stringify(body));
  });
  await new Promise((resolve) => server.listen(0, "127.0.0.1", resolve));
  const origin = `http://127.0.0.1:${server.address().port}`;
  const client = createClient({
    token: "t",
    repository: REPO,
    sleep: async () => {},
    fetchImpl: (url, init) => fetch(url.replace("https://api.github.com", origin), init),
  });
  try {
    return await fn(client, requests);
  } finally {
    server.closeAllConnections();
    server.close();
  }
}
