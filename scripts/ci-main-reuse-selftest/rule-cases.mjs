// One or more cases per rule. Each changes ONE fact of the passing world, so that only the named rule can stop it: the
// mutation mode removes that rule and the same case must then answer "reuse".
import { H, M, job, jobList } from "./fixture.mjs";

const unarchived = { path: "hel-999-done-but-unarchived", type: "tree", sha: "4".repeat(40) };

/** The passing world turned into a `backend` PR that ran no frontend test. */
export function backendOnly(w, files = [{ filename: "backend/src/main/scala/A.scala" }]) {
  const branch = "task/backend/some-work/HEL-606";
  w.branch = w.pulls[0].head.ref = w.runs[0].head_branch = branch;
  w.compareMerge.files = files;
  w.jobs = jobList(["hygiene", "backend-compile", "backend", "docker-image"]);
}

const previous = (change) => (w) => {
  backendOnly(w);
  change(w.previousRuns);
};

export const RULE_CASES = [
  ["R1", "switch set to off", (w) => (w.input.switchValue = "off"), /switched off/],
  ["R1", "switch set to an unknown value", (w) => (w.input.switchValue = "On"), /switched off/],
  ["R2", "not a push", (w) => (w.input.eventName = "workflow_dispatch"), /event is workflow_/],
  ["R2", "not main", (w) => (w.input.ref = "refs/heads/release"), /ref is refs\/heads\/release/],
  ["R2", "forced push", (w) => (w.input.forced = "true"), /forced/],
  ["R2", "forced is unknown", (w) => (w.input.forced = ""), /forced, or that is unknown/],
  ["R2", "re-run of all jobs", (w) => (w.input.runAttempt = "2"), /attempt 2/],
  [
    "R3",
    "base in another repository",
    (w) => (w.pulls[0].base.repo.full_name = "someone/helio"),
    /another repository/,
  ],
  ["R3", "the PR was never merged", (w) => (w.pulls[0].merged_at = null), /no merged pull request/],
  [
    "R3",
    "head in a fork",
    (w) => (w.pulls[0].head.repo.full_name = "someone/helio"),
    /another repository/,
  ],
  ["R3", "base is not main", (w) => (w.pulls[0].base.ref = "develop"), /base is develop/],
  [
    "R3",
    "two merged PRs claim the commit",
    (w) => w.pulls.push(structuredClone(w.pulls[0])),
    /2 merged pull requests/,
  ],
  [
    "R4",
    "the PR is part of a stack",
    (w) => (w.record.stack = { id: 7, base: { ref: "main" } }),
    /part of a stack/,
  ],
  [
    "R4",
    "a second PR from the same branch",
    (w) => w.branchPulls.push({ number: 1500 }),
    /only pull request/,
  ],
  [
    "R4",
    "base_ref_changed",
    (w) => w.events.push({ event: "base_ref_changed" }),
    /base was changed \(base_ref_changed\)/,
  ],
  [
    "R4",
    "automatic_base_change_succeeded",
    (w) => w.events.push({ event: "automatic_base_change_succeeded" }),
    /base was changed \(automatic_base_change_succeeded\)/,
  ],
  [
    "R4",
    "a full page of issue events",
    (w) => (w.events = Array.from({ length: 100 }, () => ({ event: "commented" }))),
    /full page of issue events/,
  ],
  ["R4", "an issue event without a name", (w) => w.events.push({}), /event has no name/],
  ["R5", "main moved past the PR head", (w) => (w.compareHead.behind_by = 1), /not contained/],
  ["R5", "compare without behind_by", (w) => delete w.compareHead.behind_by, /not contained/],
  [
    "R6",
    "tree differs from the tested tree",
    (w) => (w.runs[0].head_commit.tree_id = "5".repeat(40)),
    /differs from the tested tree/,
  ],
  [
    "R7",
    "workflow changed",
    (w) => w.compareMerge.files.push({ filename: ".github/workflows/ci.yml" }),
    /changes \.github\/workflows\/ci\.yml/,
  ],
  [
    "R7",
    "a composite action changed",
    (w) => w.compareMerge.files.push({ filename: ".github/actions/e2e-setup/action.yml" }),
    /changes \.github\/actions\/e2e-setup\/action\.yml/,
  ],
  [
    "R7",
    "file renamed out of scripts/",
    (w) =>
      w.compareMerge.files.push({ filename: "tools/x.mjs", previous_filename: "scripts/x.mjs" }),
    /changes scripts\/x\.mjs/,
  ],
  [
    "R7",
    "root package.json changed",
    (w) => w.compareMerge.files.push({ filename: "package.json" }),
    /changes package\.json/,
  ],
  [
    "R7",
    "300 changed files",
    (w) => (w.compareMerge.files = Array.from({ length: 300 }, (_, i) => ({ filename: `a/${i}` }))),
    /300 changed files/,
  ],
  [
    "R8",
    "a newer run is still in progress",
    (w) =>
      w.runs.push({
        ...w.runs[0],
        id: w.runs[0].id + 1,
        status: "in_progress",
        conclusion: null,
      }),
    /is in_progress/,
  ],
  [
    "R8",
    "a newer run failed",
    (w) => w.runs.push({ ...w.runs[0], id: w.runs[0].id + 1, conclusion: "failure" }),
    /concluded failure/,
  ],
  [
    "R8",
    "a newer run was cancelled",
    (w) => w.runs.push({ ...w.runs[0], id: w.runs[0].id + 1, conclusion: "cancelled" }),
    /concluded cancelled/,
  ],
  [
    "R9",
    "one leg skipped",
    (w) => (w.jobs.find((j) => j.name === "backend (3)").conclusion = "skipped"),
    /backend \(3\) is skipped/,
  ],
  [
    "R9",
    "one leg missing",
    (w) => (w.jobs = w.jobs.filter((j) => j.name !== "backend (4)")),
    /missing job backend \(4\)/,
  ],
  ["R9", "an extra job", (w) => w.jobs.push(job("backend (15)")), /unexpected job backend \(15\)/],
  [
    "R9",
    "a moved file's new name needed the frontend suite the run left out",
    (w) =>
      backendOnly(w, [
        { filename: "frontend/src/A.ts", previous_filename: "backend/src/main/scala/A.scala" },
        { filename: "backend/src/main/scala/B.scala" },
      ]),
    /job frontend is skipped, not success/,
  ],
  [
    "R9",
    "a moved file's old name needed the backend suite the run left out",
    (w) => {
      w.branch = w.pulls[0].head.ref = w.runs[0].head_branch = "task/frontend/some-work/HEL-606";
      w.compareMerge.files = [
        { filename: "frontend/src/A.ts", previous_filename: "backend/src/main/scala/A.scala" },
      ];
      w.jobs = jobList(["hygiene", "frontend", "frontend-jest"]);
    },
    /job backend(-compile)? is skipped, not success/,
  ],
  [
    "R9",
    "a selected job that was left out",
    (w) => (w.jobs = jobList(["hygiene", "frontend", "frontend-jest", "backend-compile"])),
    /is skipped, not success/,
  ],
  [
    "R9",
    "a docs PR whose job list ran hygiene",
    (w) => {
      backendOnly(w, [{ filename: "docs/a.md" }]);
      w.branch = w.pulls[0].head.ref = w.runs[0].head_branch = "docs/some-page/HEL-606";
    },
    /job hygiene is success, not skipped/,
  ],
  [
    "R9",
    "one browser leg skipped",
    (w) => {
      w.jobs = [...w.jobs.filter((j) => j.name !== "e2e"), job("e2e (1)"), job("e2e (2)")];
    },
    /missing job e2e \(3\)/,
  ],
  [
    "R11",
    "the previous tip is red",
    previous((runs) => (runs[0].conclusion = "failure")),
    /left out frontend and main's previous tip concluded failure/,
  ],
  [
    "R11",
    "the previous tip was cancelled",
    previous((runs) => (runs[0].conclusion = "cancelled")),
    /concluded cancelled/,
  ],
  [
    "R11",
    "the previous tip has no run",
    previous((runs) => runs.splice(0)),
    /previous tip has no CI run/,
  ],
  [
    "R11",
    "the previous tip is still running",
    previous((runs) => Object.assign(runs[0], { status: "in_progress", conclusion: null })),
    /still in_progress/,
  ],
  [
    "R11",
    "a newer run of the previous tip failed",
    previous((runs) => runs.push({ ...runs[0], id: runs[0].id + 1, conclusion: "failure" })),
    /concluded failure/,
  ],
  [
    "R9",
    "a main-only job that ran",
    (w) => w.jobs.push(job("main-caches")),
    /main-caches is success/,
  ],
  ["R9", "a job listed twice", (w) => w.jobs.push(job("frontend")), /frontend is listed twice/],
  [
    "R9",
    "a job not completed",
    (w) => (w.jobs.find((j) => j.name === "security").status = "in_progress"),
    /job security is success/,
  ],
  [
    "R10",
    "an unarchived change from an earlier merge",
    (w) => w.changesTree.tree.push(unarchived),
    /unarchived OpenSpec change hel-999/,
  ],
];

// Doubt: records that are missing, truncated or unavailable. No single rule removal turns these into a proof.
export const DOUBT_CASES = [
  ["the PR list stays empty", (w) => (w.pulls = []), /no merged pull request/],
  ["only another PR is listed", (w) => (w.pulls[0].merge_commit_sha = H), /no merged pull request/],
  ["no run for the head", (w) => (w.runs = []), /no pull_request run/],
  [
    "the run is of another workflow file",
    (w) => (w.runs[0].path = ".github/workflows/other.yml"),
    /no pull_request run/,
  ],
  [
    "the run is from another repository",
    (w) => (w.runs[0].head_repository.full_name = "x/helio"),
    /no pull_request run/,
  ],
  [
    "the run is of another branch",
    (w) => (w.runs[0].head_branch = "other-branch"),
    /no pull_request run/,
  ],
  [
    "the run is of another commit",
    (w) => (w.runs[0].head_sha = "7".repeat(40)),
    /no pull_request run/,
  ],
  ["the run is of another event", (w) => (w.runs[0].event = "push"), /no pull_request run/],
  ["a truncated run list", (w) => (w.runsTotal = 101), /truncated run list/],
  ["a run record without a tree", (w) => delete w.runs[0].head_commit, /run record has no tree/],
  ["a full page of jobs", (w) => (w.jobsTotal = 140), /truncated job list/],
  ["a truncated tree", (w) => (w.changesTree.truncated = true), /truncated/],
  ["no openspec directory", (w) => (w.rootTree.tree = []), /openspec is not a directory/],
  ["no tree on the commit", (w) => delete w.commit.tree, /tree/],
  ["compare without files", (w) => delete w.compareMerge.files, /no file list/],
  ["an HTTP error", (w) => (w.fail = (p) => p.startsWith("compare/")), /request timed out/],
  [
    "jobs unavailable",
    (w) => {
      w.fail = (p) => p.includes("/jobs?");
      w.failWith = "HTTP 500";
    },
    /HTTP 500/,
  ],
  ["a matrix the parser does not know", (w) => (w.input.ciYaml = "jobs:\n  a: { uses: x }"), /a/],
  ["the PR's own record is of another PR", (w) => (w.record.number = 1), /record is unreadable/],
  ["no before commit", (w) => (w.input.before = "0".repeat(40)), /before/],
  ["a malformed pushed sha", (w) => (w.input.sha = M.slice(0, 7)), /sha/],
];
