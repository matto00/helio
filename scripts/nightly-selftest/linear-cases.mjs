// Key handling and failures of Linear (linear.mjs through tickets.mjs).
import assert from "node:assert/strict";
import { test } from "../ci-main-reuse-selftest/harness.mjs";
import { KEY, withLinear } from "./fake-linear.mjs";
import { RED } from "./tickets-cases.mjs";
import { load } from "./subject.mjs";

async function failing(fail, extra = {}) {
  const { main } = await load("scripts/nightly/tickets.mjs");
  return withLinear({ fail, ...extra }, async (endpoint, world) => {
    const lines = [];
    const code = await main({
      env: { LINEAR_CI_API_KEY: KEY, NIGHTLY_RESULT: "failure", GITHUB_RUN_ID: "5" },
      files: { red: { red: RED }, flaky: { findings: [] } },
      endpoint,
      sleep: async () => {},
      log: (line) => lines.push(line),
    });
    return { code, world, log: lines.join("\n") };
  });
}

const secretBody = { errors: [{ message: `bad ${KEY}`, extensions: { code: "AUTH_X" } }] };

export function linearTests() {
  test("linear: a refused key is said once, not retried", async () => {
    for (const status of [401, 403]) {
      const out = await failing(() => ({ status, body: secretBody }));
      assert.equal(out.code, 1);
      assert.equal(out.world.calls.length, 1);
      assert.match(out.log, new RegExp(`Linear refused the key \\(HTTP ${status}, AUTH_X\\)`));
    }
  });
  test("linear: a refused request is not retried", async () => {
    const out = await failing(() => ({ status: 400, body: { errors: [{}] } }));
    assert.equal(out.world.calls.length, 1);
    assert.match(out.log, /Linear refused the request \(HTTP 400\)/);
  });
  test("linear: errors in a 200 answer are a refused request", async () => {
    const out = await failing(() => ({
      status: 200,
      body: { errors: [{ extensions: { code: "INVALID_INPUT" } }] },
    }));
    assert.equal(out.code, 1);
    assert.match(out.log, /Linear refused the request/);
  });
  test("linear: a network error, 429 and 5xx get 3 attempts", async () => {
    for (const failure of [{ drop: true }, { status: 429 }, { status: 503 }]) {
      const out = await failing(() => failure);
      assert.equal(out.code, 1);
      assert.equal(out.world.calls.length, 3);
      assert.match(out.log, /Linear could not be reached/);
    }
  });
  test("linear: a rate limit answered as 400 is retried", async () => {
    const limited = { status: 400, body: { errors: [{ extensions: { code: "RATELIMITED" } }] } };
    const out = await failing((op, n) => (op === "Context" && n === 1 ? limited : undefined));
    assert.equal(out.code, 0);
  });
  test("linear: a create whose answer was lost is looked up, not sent again", async () => {
    const out = await failing((op) => (op === "Create" ? { drop: true, apply: true } : undefined));
    assert.equal(out.code, 0);
    assert.equal(out.world.created.length, 1);
    assert.equal(out.world.calls.filter((c) => c === "Create").length, 1);
  });
  test("linear: a create that never arrived is sent again", async () => {
    const out = await failing((op, n) =>
      op === "Create" && n === 1 ? { status: 503 } : undefined,
    );
    assert.equal(out.code, 0);
    assert.equal(out.world.created.length, 1);
  });
  test("linear: a comment whose answer was lost is not added twice", async () => {
    const open = (await import("./fake-linear.mjs")).ticket(1, {
      description: "helio-nightly-red",
    });
    const out = await failing(
      (op) => (op === "Comment" ? { status: 502, apply: true } : undefined),
      { tickets: [open] },
    );
    assert.equal(out.code, 0);
    assert.equal(out.world.comments.length, 1);
  });
  // A text holding the link of a run whose number starts with this run's is not this run's write.
  const longer = `Run: ${RED.runUrl}2\n\nhelio-night-2026-12-28`;
  const onceRefused = (name) => (op, n) => (op === name && n === 1 ? { status: 503 } : undefined);

  test("linear: the lost-answer lookup of a create is not fooled by a longer run number", async () => {
    const other = (await import("./fake-linear.mjs")).ticket(1, {
      title: "Nightly browser checks are failing",
      description: longer,
    });
    const out = await failing(onceRefused("Create"), { tickets: [other] });
    assert.equal(out.code, 0, out.log);
    assert.equal(out.world.created.length, 1);
  });
  test("linear: the lost-answer lookup of a comment is not fooled by a longer run number", async () => {
    const open = (await import("./fake-linear.mjs")).ticket(1, {
      description: "helio-nightly-red",
      comments: [longer.replace("12-28", "12-27")],
    });
    const out = await failing(onceRefused("Comment"), { tickets: [open] });
    assert.equal(out.code, 0, out.log);
    assert.equal(out.world.comments.length, 1);
  });
  const cut = { status: 200, raw: '{"data":{"issu' };
  test("linear: a cut-off reply is not a refusal, and gets 3 attempts", async () => {
    const out = await failing(() => cut);
    assert.equal(out.code, 1);
    assert.equal(out.world.calls.length, 3, out.log);
    assert.match(out.log, /Linear could not be reached/);
  });
  test("linear: a create whose reply was cut off is looked up, not sent again", async () => {
    const out = await failing((op) => (op === "Create" ? { ...cut, apply: true } : undefined));
    assert.equal(out.code, 0, out.log);
    assert.equal(out.world.calls.filter((c) => c === "Create").length, 1);
    assert.equal(out.world.created.length, 1);
  });
  test("linear: the key goes only in the Authorization header and is never printed", async () => {
    const out = await failing(() => ({ status: 401, body: secretBody }));
    assert.equal(out.world.auth[0], KEY);
    assert.ok(!out.log.includes(KEY));
  });
  test("linear: the endpoint is Linear's and no environment variable changes it", async () => {
    const { ENDPOINT, createLinear } = await load("scripts/nightly/linear.mjs");
    assert.equal(ENDPOINT, "https://api.linear.app/graphql");
    const asked = [];
    process.env.LINEAR_ENDPOINT = process.env.LINEAR_API_URL = "http://127.0.0.1:1/";
    const linear = createLinear({
      key: KEY,
      sleep: async () => {},
      fetchImpl: async (url) => {
        asked.push(url);
        return new Response('{"data":{"issues":{"nodes":[]}}}', { status: 200 });
      },
    });
    await linear.holding("x");
    delete process.env.LINEAR_ENDPOINT;
    delete process.env.LINEAR_API_URL;
    assert.deepEqual(asked, [ENDPOINT]);
  });
  test("linear: without the key the job fails and says so", async () => {
    const { main } = await load("scripts/nightly/tickets.mjs");
    const lines = [];
    const code = await main({
      env: { NIGHTLY_RESULT: "failure", GITHUB_RUN_ID: "5" },
      files: { red: { red: RED } },
      endpoint: "http://127.0.0.1:1/graphql",
      log: (line) => lines.push(line),
    });
    assert.equal(code, 1);
    assert.match(lines.join("\n"), /LINEAR_CI_API_KEY is not set/);
  });
}
