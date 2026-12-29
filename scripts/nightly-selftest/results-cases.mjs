// The nightly result of a run and of a commit (results.mjs), and the skip rule (decide.mjs).
import assert from "node:assert/strict";
import { test } from "../ci-main-reuse-selftest/harness.mjs";
import { job, OLD, run, SHA, withGitHub } from "./fake-github.mjs";
import { load } from "./subject.mjs";

const result = (id, conclusion, extra = {}) =>
  run(id, [[job(id * 10, "nightly-result", conclusion)]], extra);

async function commitState(runs) {
  const R = await load("scripts/nightly/results.mjs");
  return withGitHub({ runs, anyBranch: true }, async (client) => {
    const listed = await R.nightlyRuns(client, { sha: SHA });
    return (await R.commitResult(client, listed)).state;
  });
}

async function decided(runs, { event = "schedule", runId = 1, data = {} } = {}) {
  const { decide } = await load("scripts/nightly/decide.mjs");
  return withGitHub({ runs, ...data }, (client) =>
    decide({ event, sha: SHA, runId: String(runId), client }),
  );
}

export function resultsTests() {
  test("results: success is green, failure is red", async () => {
    assert.equal(await commitState([result(2, "success")]), "green");
    assert.equal(await commitState([result(2, "failure")]), "red");
  });
  test("results: a skipped night is no result", async () => {
    assert.equal(await commitState([result(2, "skipped")]), "none");
  });
  test("results: a cancelled run is no result", async () => {
    assert.equal(await commitState([result(2, "cancelled")]), "none");
  });
  test("results: a run that has not finished is running", async () => {
    const running = run(3, [[job(30, "sweep (1)", null)]], { status: "in_progress" });
    assert.equal(await commitState([running]), "running");
  });
  test("results: a pull request run and another branch do not count", async () => {
    assert.equal(await commitState([result(2, "success", { event: "pull_request" })]), "none");
    assert.equal(await commitState([result(2, "success", { head_branch: "topic" })]), "none");
  });
  test("results: an old weekly run without the result job counts for nothing", async () => {
    assert.equal(await commitState([run(2, [[job(20, "e2e-slow", "success")]])]), "none");
  });
  test("results: the newest finished result wins, also over a newer run still going", async () => {
    const older = result(2, "success", { created_at: "2026-12-26T00:00:00Z" });
    const newer = result(3, "failure", { created_at: "2026-12-27T00:00:00Z" });
    const going = run(4, [[]], { status: "queued", created_at: "2026-12-28T00:00:00Z" });
    assert.equal(await commitState([older, newer, going]), "red");
  });
  test("results: the latest attempt decides", async () => {
    const rerun = run(2, [
      [job(20, "nightly-result", "failure")],
      [job(21, "nightly-result", "success")],
    ]);
    assert.equal(await commitState([rerun]), "green");
  });

  test("decide: the asking run is left out, so a new commit runs", async () => {
    const self = run(1, [[job(10, "decide", null)]], { status: "in_progress" });
    assert.equal((await decided([self])).run, true);
  });
  test("decide: a green or red result for the commit skips", async () => {
    assert.equal((await decided([result(2, "success")])).run, false);
    assert.equal((await decided([result(2, "failure")])).run, false);
  });
  test("decide: another run still going skips, however old", async () => {
    const going = run(2, [[]], { status: "queued", created_at: "2026-01-01T00:00:00Z" });
    assert.equal((await decided([going])).run, false);
  });
  test("decide: a result for another commit does not skip", async () => {
    assert.equal((await decided([result(2, "success", { head_sha: OLD })])).run, true);
  });
  test("decide: unreadable records run the tests", async () => {
    const answer = await decided([result(2, "success")], { data: { broken: /runs/ } });
    assert.equal(answer.run, true);
    assert.match(answer.reason, /could not/i);
  });
  test("decide: a manual start and a pull request always run, and print the schedule answer", async () => {
    for (const event of ["workflow_dispatch", "pull_request"]) {
      const answer = await decided([result(2, "success")], { event });
      assert.equal(answer.run, true);
      assert.equal(answer.schedule.run, false);
    }
  });
}
