// One merge that passes every rule, shaped like GitHub's real answers for PR #1595 (merge commit 8c5e5b1c2). Each case
// copies this world and changes ONE fact. The ci.yml here is frozen on purpose: matrix changes in the real file (checked
// by structure-cases.mjs) must not move these cases.
export const REPO = "matto00/helio";
export const M = "8c5e5b1c267dcdfaa2b130608f77cb998232343e";
export const P = "eafddcf19df5bb3bffc50d16fb0291ffd7d7cb20";
export const H = "af2ca0382444af2395e39159930045d0d9e56967";
export const TREE = "9600812ec784ff579478075e49c506782d24102c";
export const BRANCH = "feature/incremental-source-sync/HEL-606";
export const RUN_ID = 52128448128;
const OPENSPEC_TREE = "1111111111111111111111111111111111111111";
const CHANGES_TREE = "2222222222222222222222222222222222222222";

const range = (from, n) => Array.from({ length: n }, (_, i) => from + i);
const MATRICES = {
  "frontend-jest": range(1, 3),
  backend: range(0, 5),
  e2e: range(1, 14),
  "e2e-sweep": range(1, 3),
};
const ALWAYS = ["select", "security", "ci-complete"];
const PLAIN = [
  "hygiene",
  "docs-checks",
  "frontend",
  "backend-compile",
  "docker-image",
  "e2e-prod-build",
];
const PART_MATRIX = "${{ fromJSON(needs.select.outputs.part_shards) }}";

export const CI_YAML = [
  "jobs:",
  ...[...ALWAYS, ...PLAIN].map((id) => `  ${id}: {}`),
  ...Object.entries(MATRICES).map(
    ([id, legs]) => `  ${id}: { strategy: { matrix: { shard: [${legs.join(", ")}] } } }`,
  ),
  `  e2e-part: { strategy: { matrix: { shard: "${PART_MATRIX}" } } }`,
  "  reuse: {}",
  "  main-caches: {}",
].join("\n");

const job = (name, conclusion = "success") => ({ name, status: "completed", conclusion });

export const legsOf = (id) => MATRICES[id].map((n) => `${id} (${n})`);

/** The job list of a PR run in which the jobs `ran` ran (all legs) and every other job was skipped. */
export function jobList(ran) {
  return [
    ...[...ALWAYS, ...ran].flatMap((id) =>
      MATRICES[id] ? legsOf(id).map((name) => job(name)) : [job(id)],
    ),
    ...[...PLAIN, ...Object.keys(MATRICES), "e2e-part"]
      .filter((id) => !ran.includes(id))
      .map((id) => job(id, "skipped")),
  ];
}

// What the passing world's PR (frontend and backend, no browser test) runs.
export const BOTH_JOBS = [
  "hygiene",
  "frontend",
  "frontend-jest",
  "backend-compile",
  "backend",
  "docker-image",
];

export function world() {
  return {
    input: {
      switchValue: "",
      eventName: "push",
      ref: "refs/heads/main",
      forced: "false",
      runAttempt: "1",
      before: P,
      sha: M,
      repository: REPO,
      ciYaml: CI_YAML,
    },
    pulls: [
      {
        number: 1595,
        merge_commit_sha: M,
        merged_at: "2026-12-27T16:26:17Z",
        base: { ref: "main", repo: { full_name: REPO } },
        head: { ref: BRANCH, sha: H, repo: { full_name: REPO } },
      },
    ],
    // GET pulls/<n>: GitHub omits `stack` for a PR that is in no stack.
    record: { number: 1595 },
    branchPulls: [{ number: 1595 }],
    events: [{ event: "merged" }, { event: "closed" }, { event: "head_ref_deleted" }],
    compareHead: { status: "ahead", behind_by: 0, files: [] },
    compareMerge: {
      status: "ahead",
      behind_by: 0,
      files: [
        { filename: "backend/src/main/scala/A.scala" },
        { filename: "frontend/package.json" },
      ],
    },
    commit: { sha: M, tree: { sha: TREE }, parents: [{ sha: P }] },
    rootTree: { truncated: false, tree: [{ path: "openspec", type: "tree", sha: OPENSPEC_TREE }] },
    openspecTree: {
      truncated: false,
      tree: [{ path: "changes", type: "tree", sha: CHANGES_TREE }],
    },
    changesTree: {
      truncated: false,
      tree: [{ path: "archive", type: "tree", sha: "3".repeat(40) }],
    },
    runs: [
      {
        id: RUN_ID,
        run_number: 4112,
        run_attempt: 3,
        path: ".github/workflows/ci.yml",
        event: "pull_request",
        status: "completed",
        conclusion: "success",
        head_branch: BRANCH,
        head_sha: H,
        head_commit: { tree_id: TREE },
        head_repository: { full_name: REPO },
      },
    ],
    jobs: jobList(BOTH_JOBS),
    // The push run of main's previous tip.
    previousRuns: [
      {
        id: RUN_ID - 100,
        path: ".github/workflows/ci.yml",
        event: "push",
        status: "completed",
        conclusion: "success",
        head_branch: "main",
        head_sha: P,
        head_repository: { full_name: REPO },
      },
    ],
  };
}

export { job };

export function clientFor(w) {
  const calls = [];
  // `w.branch` is the PR's head branch: not read from `w.pulls`, which a case may make lag.
  const branch = w.branch ?? BRANCH;
  const routes = {
    [`commits/${M}/pulls?per_page=100`]: () => w.pulls,
    [`pulls?head=${encodeURIComponent(`matto00:${branch}`)}&state=all&per_page=100`]: () =>
      w.branchPulls,
    [`actions/workflows/ci.yml/runs?head_sha=${P}&event=push&per_page=100`]: () => ({
      total_count: w.previousRuns.length,
      workflow_runs: w.previousRuns,
    }),
    "pulls/1595": () => w.record,
    "issues/1595/events?per_page=100": () => w.events,
    [`compare/${P}...${H}?per_page=1`]: () => w.compareHead,
    [`compare/${P}...${M}?per_page=1`]: () => w.compareMerge,
    [`git/commits/${M}`]: () => w.commit,
    [`git/trees/${TREE}`]: () => w.rootTree,
    [`git/trees/${OPENSPEC_TREE}`]: () => w.openspecTree,
    [`git/trees/${CHANGES_TREE}`]: () => w.changesTree,
    [`actions/workflows/ci.yml/runs?head_sha=${H}&event=pull_request&per_page=100`]: () => ({
      total_count: w.runsTotal ?? w.runs.length,
      workflow_runs: w.runs,
    }),
  };
  for (const r of w.runs ?? []) {
    routes[`actions/runs/${r.id}/jobs?filter=latest&per_page=100`] = () => ({
      total_count: w.jobsTotal ?? w.jobs.length,
      jobs: w.jobs,
    });
  }
  return {
    calls,
    async get(path) {
      calls.push(path);
      if (w.fail?.(path)) throw new Error(w.failWith ?? "request timed out");
      if (!routes[path]) throw new Error(`unexpected request: ${path}`);
      return structuredClone(routes[path]());
    },
    access: () => "token",
  };
}
