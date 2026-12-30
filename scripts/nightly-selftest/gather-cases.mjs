// What gets reported as the red night (gather.mjs).
import assert from "node:assert/strict";
import { test } from "../ci-main-reuse-selftest/harness.mjs";
import { annotation, commit, job, OLD, REPO, run, SHA, withGitHub } from "./fake-github.mjs";
import { load } from "./subject.mjs";

const T = { file: "a.spec.ts", title: "group › first" };
const legs = (second = "failure", third = "cancelled") => [
  job(101, "sweep (1)", "success"),
  job(102, "sweep (2)", second),
  job(103, "sweep (3)", third),
];
const redRun = (extra = {}) =>
  run(5, [[...legs(), job(104, "nightly-result", "failure")]], {
    status: "in_progress",
    ...extra,
  });
const green = run(2, [[job(201, "nightly-result", "success")]], {
  head_sha: OLD,
  created_at: "2026-12-26T03:37:00Z",
});
const data = (extra = {}) => ({
  runs: [redRun(), green],
  annotations: { 102: [annotation([T], 3)] },
  compare: { [`${OLD}...${SHA}`]: [commit(1), commit(2)] },
  ...extra,
});

async function gathered(world, runId = 5, partial = []) {
  const { gatherRed } = await load("scripts/nightly/gather.mjs");
  return withGitHub(world, (client) =>
    gatherRed({
      client,
      repository: REPO,
      runId: String(runId),
      onPartial: (p) => partial.push(p),
    }),
  );
}

export function gatherTests() {
  test("gather: a red browser leg of the normal suite or the prod-build job is named", async () => {
    const night = run(
      5,
      [
        [
          job(101, "sweep (1)", "success"),
          job(105, "e2e (4)", "failure"),
          job(106, "e2e-prod-build", "failure"),
          job(104, "nightly-result", "failure"),
        ],
      ],
      { status: "in_progress" },
    );
    const red = await gathered(
      data({ runs: [night, green], annotations: { 105: [annotation([T], 1)] } }),
    );
    assert.deepEqual(red.tests, [T]);
    assert.deepEqual(red.unnamed, ["e2e-prod-build"]);
  });
  test("gather: a red run names its tests, the legs without a name, and the commits", async () => {
    const red = await gathered(data());
    assert.equal(red.runId, 5);
    assert.equal(red.night, "2026-12-28");
    assert.deepEqual(red.tests, [T]);
    assert.equal(red.failed, 3);
    assert.deepEqual(red.unnamed, ["sweep (3)"]);
    assert.equal(red.lastGreen.sha, OLD);
    assert.deepEqual(
      red.commits.map((c) => c.subject),
      ["HEL-2 change 2", "HEL-1 change 1"],
    );
    assert.equal(red.commitsMore, 0);
  });
  test("gather: the newest 40 commits, then how many more", async () => {
    const all = Array.from({ length: 230 }, (_, i) => commit(i + 1));
    const red = await gathered(data({ compare: { [`${OLD}...${SHA}`]: all } }));
    assert.equal(red.commits.length, 40);
    assert.equal(red.commits[0].subject, "HEL-230 change 230");
    assert.equal(red.commits[39].subject, "HEL-191 change 191");
    assert.equal(red.commitsMore, 190);
  });
  test("gather: no green night on record says so", async () => {
    const red = await gathered(data({ runs: [redRun()] }));
    assert.equal(red.lastGreen, null);
    assert.deepEqual(red.commits, []);
  });
  test("gather: a green run reports nothing", async () => {
    const ok = run(5, [[job(104, "nightly-result", "success")]], { status: "in_progress" });
    assert.equal(await gathered(data({ runs: [ok, green] })), null);
  });
  test("gather: a skipped night reports the commit's earlier red run", async () => {
    const skipped = run(7, [[job(701, "nightly-result", "skipped")]], {
      status: "in_progress",
      created_at: "2026-12-29T03:37:00Z",
    });
    const red = await gathered(
      data({ runs: [skipped, redRun({ status: "completed" }), green] }),
      7,
    );
    assert.equal(red.runId, 5);
    assert.equal(red.night, "2026-12-28");
  });
  test("gather: a skipped night after a green result reports nothing", async () => {
    const skipped = run(7, [[job(701, "nightly-result", "skipped")]], { status: "in_progress" });
    const ok = run(6, [[job(601, "nightly-result", "success")]], {
      created_at: "2026-12-28T05:00:00Z",
    });
    const world = data({ runs: [skipped, ok, redRun({ status: "completed" })] });
    assert.equal(await gathered(world, 7), null);
  });
  test("gather: unreadable details still leave the run and the night", async () => {
    const partial = [];
    await assert.rejects(gathered(data({ broken: /annotations/ }), 5, partial), /annotations/);
    assert.equal(partial[0].runId, 5);
    assert.equal(partial[0].night, "2026-12-28");
    assert.equal(partial[0].detailsMissing, true);
  });
}
