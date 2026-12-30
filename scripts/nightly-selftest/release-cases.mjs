// The release check (scripts/release/require-rc.mjs, HEL-2334 D10), run as cut-release.sh runs it: in a throwaway
// repository with a local bare origin, with a fake `gh` first on PATH. Nothing is tagged or pushed: DRY_RUN only.
import assert from "node:assert/strict";
import { execFileSync, spawnSync } from "node:child_process";
import {
  chmodSync,
  copyFileSync,
  mkdirSync,
  mkdtempSync,
  readdirSync,
  readFileSync,
  rmSync,
  symlinkSync,
  unlinkSync,
  writeFileSync,
} from "node:fs";
import { tmpdir } from "node:os";
import { dirname, join } from "node:path";
import { CI_YAML, job, jobList, legsOf } from "../ci-main-reuse-selftest/fixture.mjs";
import { test } from "../ci-main-reuse-selftest/harness.mjs";
import { at, NODE_MODULES } from "./subject.mjs";

const COPIED = [
  "scripts/release/cut-release.sh",
  "scripts/release/require-rc.mjs",
  "scripts/ci-main-reuse/facts.mjs",
  "scripts/ci-main-reuse/workflow.mjs",
  "scripts/ci-select/areas.mjs",
  "scripts/ci-select/branch.mjs",
  "scripts/ci-select/graph.mjs",
  "scripts/ci-select/paths.mjs",
  "scripts/ci-select/plan.mjs",
  "scripts/e2e-shard/partition.mjs",
];

const GH = `#!/usr/bin/env node
const { readFileSync } = require("node:fs");
const fixtures = JSON.parse(readFileSync(process.env.FAKE_GH, "utf8"));
const [command, path] = process.argv.slice(2);
if (command !== "api" || fixtures.fail) {
  process.stderr.write("fake gh: HTTP 502\\n");
  process.exit(1);
}
const route = path.replace(/^repos\\/\\{owner\\}\\/\\{repo\\}\\/?/, "");
if (!Object.hasOwn(fixtures.routes, route)) {
  process.stderr.write("fake gh: no fixture for " + route + "\\n");
  process.exit(1);
}
console.log(JSON.stringify(fixtures.routes[route]));
`;

const REPO = "o/r";
const HEAD = "a".repeat(40);
const BRANCH = "rc/0.1.0/HEL-9";
const NOTES = "Release notes from the commit\n\nWhat changed for users.";
const RAN = [
  "hygiene",
  "frontend",
  "frontend-jest",
  "backend-compile",
  "backend",
  "docker-image",
  "e2e",
  "e2e-prod-build",
  "e2e-sweep",
];

/** A repository whose `origin/main` tip is the "merge" of the rc pull request: the notes on top of one commit. */
function repository({ notes = NOTES } = {}) {
  const dir = mkdtempSync(join(tmpdir(), "rc-release-"));
  const work = join(dir, "work");
  const git = (...args) =>
    execFileSync("git", ["-C", work, "-c", "user.name=t", "-c", "user.email=t@t", ...args], {
      encoding: "utf8",
      env: { PATH: process.env.PATH, HOME: dir, GIT_CONFIG_NOSYSTEM: "1" },
    }).trim();
  const write = (path, text) => {
    mkdirSync(join(work, dirname(path)), { recursive: true });
    writeFileSync(join(work, path), text);
  };
  mkdirSync(work, { recursive: true });
  git("init", "-q", "-b", "main");
  for (const path of COPIED) {
    mkdirSync(join(work, dirname(path)), { recursive: true });
    copyFileSync(at(path), join(work, path));
  }
  // Above the repository, so that it is never committed; the workflow parser needs js-yaml.
  symlinkSync(NODE_MODULES, join(dir, "node_modules"));
  write(".github/workflows/ci.yml", CI_YAML);
  write("frontend/a.txt", "a");
  git("add", "-A");
  git("commit", "-qm", "HEL-1 first");
  const before = git("rev-parse", "HEAD");
  if (notes) write("docs/releases/v0.1.0.md", notes);
  else write("frontend/b.txt", "b");
  git("add", "-A");
  git("commit", "-qm", "HEL-9 release candidate");
  execFileSync("git", ["clone", "-q", "--bare", work, join(dir, "origin.git")]);
  git("remote", "add", "origin", join(dir, "origin.git"));
  git("fetch", "-q", "origin");
  mkdirSync(join(dir, "bin"));
  writeFileSync(join(dir, "bin/gh"), GH);
  chmodSync(join(dir, "bin/gh"), 0o755);
  mkdirSync(join(dir, "tmp"));
  const tree = git("rev-parse", "HEAD^{tree}");
  return { dir, work, git, write, sha: git("rev-parse", "HEAD"), before, tree };
}

const pull = (number, sha, ref = BRANCH) => ({
  number,
  merge_commit_sha: sha,
  merged_at: "2026-12-30T10:00:00Z",
  base: { ref: "main", repo: { full_name: REPO } },
  head: { ref, sha: HEAD, repo: { full_name: REPO } },
});

/** GitHub's records for the passing case; a case changes one of them. */
function world({ sha, tree }) {
  return {
    pulls: [pull(5, sha)],
    branchPulls: [{ number: 5 }],
    records: { 5: { number: 5 } },
    events: { 5: [{ event: "merged" }] },
    compare: { behind_by: 0 },
    tree,
    runs: [
      {
        id: 70,
        path: ".github/workflows/ci.yml",
        event: "pull_request",
        status: "completed",
        conclusion: "success",
        head_branch: BRANCH,
        head_sha: HEAD,
        head_commit: { tree_id: tree },
        head_repository: { full_name: REPO },
      },
    ],
    jobs: jobList(RAN),
  };
}

function routes(w, { sha, before }) {
  const head = encodeURIComponent(`o:${w.pulls[0]?.head.ref ?? BRANCH}`);
  const found = {
    "": { full_name: REPO },
    [`commits/${sha}/pulls?per_page=100`]: w.pulls,
    [`pulls?head=${head}&state=all&per_page=100`]: w.branchPulls,
    [`compare/${before}...${HEAD}?per_page=1`]: w.compare,
    [`git/commits/${sha}`]: { tree: { sha: w.tree } },
    [`actions/workflows/ci.yml/runs?head_sha=${HEAD}&event=pull_request&per_page=100`]: {
      total_count: w.runs.length,
      workflow_runs: w.runs,
    },
  };
  for (const [n, record] of Object.entries(w.records)) found[`pulls/${n}`] = record;
  for (const [n, list] of Object.entries(w.events)) found[`issues/${n}/events?per_page=100`] = list;
  for (const run of w.runs)
    found[`actions/runs/${run.id}/jobs?filter=latest&per_page=100`] = {
      total_count: w.jobs.length,
      jobs: w.jobs,
    };
  return found;
}

/** Asks the check (`script: "check"`) or the whole release script in DRY_RUN (`"cut"`). */
function ask(mutate, { script = "check", env = {}, notes, from = ".", prepare, version } = {}) {
  const repo = repository({ notes });
  try {
    const w = world(repo);
    mutate?.(w);
    prepare?.(repo);
    const file = join(repo.dir, "gh.json");
    writeFileSync(file, JSON.stringify({ fail: w.fail, routes: routes(w, repo) }));
    const [command, args] =
      script === "check"
        ? [
            "node",
            [join(repo.work, "scripts/release/require-rc.mjs"), repo.sha, version ?? "v0.1.0"],
          ]
        : ["bash", [join(repo.work, "scripts/release/cut-release.sh"), "0.1"]];
    const done = spawnSync(command, args, {
      cwd: join(repo.work, from),
      encoding: "utf8",
      env: {
        PATH: `${join(repo.dir, "bin")}:${process.env.PATH}`,
        HOME: repo.dir,
        TMPDIR: join(repo.dir, "tmp"),
        FAKE_GH: file,
        DRY_RUN: "1",
        ...env,
      },
    });
    return {
      code: done.status,
      text: done.stdout + done.stderr,
      sha: repo.sha,
      left: readdirSync(join(repo.dir, "tmp")),
      refs: repo.git("ls-remote", "origin"),
    };
  } finally {
    unlinkSync(join(repo.dir, "node_modules"));
    rmSync(repo.dir, { recursive: true, force: true });
  }
}

const skip = (id) => (w) => (w.jobs = jobList(RAN.filter((name) => name !== id)));
const otherBranch = (ref) => (w) => (w.pulls[0].head.ref = ref);

// [title, what changes in the passing world, what the refusal says]
const REFUSALS = [
  [
    "the commit is no pull request's merge",
    (w) => (w.pulls[0].merge_commit_sha = "b".repeat(40)),
    /not the merge commit of a pull request/,
  ],
  ["two pull requests claim the commit", (w) => w.pulls.push(w.pulls[0]), /2 merged pull requests/],
  ["the base was not main", (w) => (w.pulls[0].base.ref = "develop"), /base is develop/],
  ["the head is in a fork", (w) => (w.pulls[0].head.repo.full_name = "x/r"), /another repository/],
  [
    "something else was merged after the rc PR",
    otherBranch("task/frontend/x/HEL-2"),
    /from "task\/frontend\/x\/HEL-2", not from an rc\/0\.1\.0\/ branch/,
  ],
  ["the rc branch is for another version", otherBranch("rc/0.2.0/HEL-9"), /rc\/0\.2\.0\/HEL-9/],
  ["a malformed rc name", otherBranch("rc/0.1/HEL-9"), /rc\/0\.1\/HEL-9/],
  [
    "the PR was retargeted",
    (w) => w.events[5].push({ event: "base_ref_changed" }),
    /#5's base was changed/,
  ],
  [
    "an earlier PR of the branch was retargeted",
    (w) => {
      w.branchPulls.push({ number: 4 });
      w.records[4] = { number: 4 };
      w.events[4] = [{ event: "automatic_base_change_succeeded" }];
    },
    /#4's base was changed/,
  ],
  ["the PR is in a stack", (w) => (w.records[5].stack = { id: 1 }), /#5 is part of a stack/],
  ["a record of another PR", (w) => (w.records[5] = { number: 6 }), /record of #5 is unreadable/],
  [
    "main moved between the last run and the merge",
    (w) => (w.compare.behind_by = 1),
    /did not hold main's previous commit/,
  ],
  [
    "the tree differs from the tested tree",
    (w) => (w.runs[0].head_commit.tree_id = "c".repeat(40)),
    /files differ from the tested tree/,
  ],
  ["no run of the PR head", (w) => (w.runs = []), /no pull_request run/],
  ["the newest run is red", (w) => (w.runs[0].conclusion = "failure"), /concluded failure/],
  [
    "the newest run is unfinished",
    (w) => (w.runs[0] = { ...w.runs[0], status: "in_progress", conclusion: null }),
    /is in_progress/,
  ],
  ["the whole browser suite was skipped", skip("e2e"), /missing job e2e \(1\)/],
  ["the nightly copies were skipped", skip("e2e-sweep"), /missing job e2e-sweep \(1\)/],
  ["the prod-build tests were skipped", skip("e2e-prod-build"), /e2e-prod-build is skipped/],
  [
    "one browser leg is missing",
    (w) => (w.jobs = w.jobs.filter((j) => j.name !== legsOf("e2e")[3])),
    /missing job e2e \(4\)/,
  ],
  [
    "one job failed",
    (w) => (w.jobs.find((j) => j.name === "security").conclusion = "failure"),
    /job security is failure/,
  ],
  ["an unknown job", (w) => w.jobs.push(job("extra")), /unexpected job extra/],
  ["GitHub cannot be read", (w) => (w.fail = true), /could not be read.*HTTP 502/],
];

export function releaseTests() {
  test("release: a green rc PR goes on and links the run", () => {
    const out = ask();
    assert.equal(out.code, 0, out.text);
    assert.match(out.text, /rc checks: green, https:\/\/github\.com\/o\/r\/actions\/runs\/70/);
  });
  test("release: several PRs from the rc branch are fine when none was moved", () => {
    const out = ask((w) => {
      w.branchPulls.push({ number: 4 });
      w.records[4] = { number: 4 };
      w.events[4] = [{ event: "closed" }];
    });
    assert.equal(out.code, 0, out.text);
  });
  for (const [title, mutate, reason] of REFUSALS) {
    test(`release: ${title} -> refused, saying why and how to get there`, () => {
      const out = ask(mutate);
      assert.equal(out.code, 1, out.text);
      assert.match(out.text, reason);
      assert.ok(out.text.includes(`REFUSED: ${out.sha}`), out.text);
      assert.match(out.text, /rc\/0\.1\.0\/HEL-<n>/);
      assert.match(out.text, /docs\/releases\/v0\.1\.0\.md/);
      assert.match(out.text, /SKIP_RC_CHECK="<reason>"/);
    });
  }
  test("release: the override goes on and prints the commit, what was missing and the reason", () => {
    for (const [mutate, missing] of [
      [(w) => (w.runs[0].conclusion = "failure"), /concluded failure/],
      [(w) => (w.fail = true), /could not be read/],
    ]) {
      const out = ask(mutate, { env: { SKIP_RC_CHECK: "urgent fix for sign-in" } });
      assert.equal(out.code, 0, out.text);
      assert.match(out.text, missing);
      assert.ok(
        out.text.includes(`SKIPPED: rc checks for ${out.sha}. Reason: urgent fix for sign-in`),
        out.text,
      );
    }
  });
  test("release: an empty or blank override refuses", () => {
    for (const reason of ["", "   "]) {
      const out = ask(undefined, { env: { SKIP_RC_CHECK: reason } });
      assert.equal(out.code, 1, out.text);
      assert.match(out.text, /needs a reason/);
    }
  });
  test("release: SKIP_NIGHTLY_CHECK is refused with a pointer, green or not", () => {
    for (const value of ["urgent", ""]) {
      const out = ask(undefined, { env: { SKIP_NIGHTLY_CHECK: value } });
      assert.equal(out.code, 1, out.text);
      assert.match(out.text, /SKIP_NIGHTLY_CHECK is gone.*SKIP_RC_CHECK="<reason>"/);
    }
  });
  test("release: a version that is not vX.Y.Z is refused", () => {
    const out = ask(undefined, { version: "0.1" });
    assert.equal(out.code, 1, out.text);
    assert.match(out.text, /usage/);
  });
  test("release: cut-release.sh DRY_RUN goes on when green, with the notes from the commit", () => {
    const out = ask(undefined, {
      script: "cut",
      prepare: (repo) => repo.write("docs/releases/v0.1.0.md", "an edit that was not committed"),
    });
    assert.equal(out.code, 0, out.text);
    assert.match(out.text, /would push/);
    assert.ok(out.text.includes(`## v0.1.0\n\n${NOTES}\n\nReleased from`), out.text);
    assert.ok(!out.text.includes("not committed"), out.text);
  });
  test("release: RELEASE_HEADLINE wins over the notes file", () => {
    const out = ask(undefined, { script: "cut", env: { RELEASE_HEADLINE: "By hand" } });
    assert.equal(out.code, 0, out.text);
    assert.ok(out.text.includes("## v0.1.0\n\nBy hand\n"), out.text);
    assert.ok(!out.text.includes(NOTES), out.text);
  });
  test("release: under the override a commit without notes gets no headline", () => {
    const out = ask(undefined, { script: "cut", notes: null, env: { SKIP_RC_CHECK: "urgent" } });
    assert.equal(out.code, 0, out.text);
    assert.ok(out.text.includes("## v0.1.0\n\nReleased from"), out.text);
  });
  test("release: cut-release.sh DRY_RUN prints the plan, then refuses and leaves nothing", () => {
    const out = ask((w) => (w.runs[0].conclusion = "failure"), { script: "cut" });
    assert.equal(out.code, 1, out.text);
    assert.ok(out.text.indexOf("mode:") < out.text.indexOf("REFUSED"), out.text);
    assert.ok(!out.text.includes("would push"), out.text);
    assert.deepEqual(out.left, []);
    assert.ok(!out.refs.includes("release/") && !out.refs.includes("refs/tags/"), out.refs);
  });
  test("release: started in a subfolder, the answer is the same", () => {
    for (const script of ["check", "cut"]) {
      const out = ask(undefined, { script, from: "frontend" });
      assert.equal(out.code, 0, `${script}: ${out.text}`);
    }
  });
  // The workflow of the commit is what counts: the real one must read as a complete rc run.
  test("release: a complete rc run of the real ci.yml is accepted", async () => {
    const { workflowJobs } = await import("../ci-main-reuse/workflow.mjs");
    const real = readFileSync(at(".github/workflows/ci.yml"), "utf8");
    const jobs = [...workflowJobs(real)].flatMap(([id, legs]) =>
      ["docs-checks", "e2e-part"].includes(id)
        ? [job(id, "skipped")]
        : legs.map((name) => job(name)),
    );
    const { jobListProblem } = await import("../ci-main-reuse/workflow.mjs");
    const { suiteFlags } = await import("../ci-select/plan.mjs");
    assert.equal(
      jobListProblem(real, suiteFlags("rc", []), jobs, { browserAsSelected: true }),
      null,
    );
  });
}
