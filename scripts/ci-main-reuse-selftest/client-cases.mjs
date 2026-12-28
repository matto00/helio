import assert from "node:assert/strict";
import { createClient } from "../ci-main-reuse/github.mjs";
import { test } from "./harness.mjs";

const reply = (status, body = {}) => ({ status, ok: status < 300, json: async () => body });

function client(replies, opts = {}) {
  const seen = [];
  const c = createClient({
    token: "t",
    repository: "o/r",
    sleep: async () => {},
    fetchImpl: async (url, init) => {
      seen.push({ url, auth: init.headers.authorization });
      const next = replies[Math.min(seen.length, replies.length) - 1];
      if (next instanceof Error) throw next;
      return next;
    },
    ...opts,
  });
  return { c, seen };
}

export function clientTests() {
  test("client: a GET answers with the token", async () => {
    const { c, seen } = client([reply(200, { a: 1 })]);
    assert.deepEqual(await c.get("x?y=1"), { a: 1 });
    assert.equal(seen[0].url, "https://api.github.com/repos/o/r/x?y=1");
    assert.equal(seen[0].auth, "Bearer t");
    assert.equal(c.access(), "token");
  });

  test("client: 403 is retried once without the token and reported", async () => {
    const { c, seen } = client([reply(403), reply(200)]);
    await c.get("x");
    assert.equal(seen[1].auth, undefined);
    assert.equal(c.access(), "anonymous");
  });

  test("client: 403 twice is an error", async () => {
    const { c, seen } = client([reply(403)]);
    await assert.rejects(c.get("x"), /HTTP 403/);
    assert.equal(seen.length, 2);
  });

  test("client: server errors and timeouts are retried a bounded number of times", async () => {
    for (const failure of [reply(502), new Error("The operation was aborted due to timeout")]) {
      const { c, seen } = client([failure]);
      await assert.rejects(c.get("x"), /HTTP 502|timeout/);
      assert.equal(seen.length, 3);
    }
    const recovered = client([reply(500), reply(200, [1])]);
    assert.deepEqual(await recovered.c.get("x"), [1]);
  });

  test("client: 404 is not retried", async () => {
    const { c, seen } = client([reply(404)]);
    await assert.rejects(c.get("x"), /HTTP 404/);
    assert.equal(seen.length, 1);
  });

  test("client: the overall time budget ends the requests", async () => {
    let t = 0;
    const { c } = client([reply(200)], { budgetMs: 5, now: () => (t += 4) });
    await c.get("x");
    await assert.rejects(c.get("x"), /time budget/);
  });
}
