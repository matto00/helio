import { areUpdatesDelayed } from "../../../services/updatesDelayed";
import { LONG_AGO, runStreamHarness } from "../test/runStreamHarness";

// HEL-2276 D8/D11: an older server, a stream that keeps failing, and a refused one. (The 404 and 405 cases are also the
// deploy-skew check of a new page on an old server.)

const h = runStreamHarness();

describe.each([404, 405])("an older server without the shared stream (%i)", (status) => {
  it("reads latest runs at once, one pipeline a second, each at most every 30 s", async () => {
    const ids = [`old${status}-a`, `old${status}-b`, `old${status}-c`];
    ids.forEach((id) => h.server.record(id, `${id}-r1`, "succeeded", LONG_AGO()));
    const watched = ids.map((id) => h.watch(id));
    await h.settled();
    h.server.lastStream().refuse(status);
    await h.settle();
    expect(h.server.latestReads).toEqual([ids[0]]);
    await h.advance(2_000);
    expect(h.server.latestReads).toEqual(ids);

    // Still asking for the stream meanwhile; refuse each attempt.
    for (let waited = 0; waited < 29_000; waited += 1_000) {
      await h.advance(1_000);
      h.server.lastStream().refuse(status);
    }
    expect(h.server.latestReads.filter((id) => id === ids[0])).toHaveLength(2);
    watched.forEach((w) => expect(w.told).not.toHaveBeenCalled());

    h.server.record(ids[1], "r2");
    for (let waited = 0; waited < 35_000; waited += 1_000) {
      await h.advance(1_000);
      h.server.lastStream().refuse(status);
    }
    expect(watched[1].told).toHaveBeenCalledTimes(1);
    expect(watched[0].told).not.toHaveBeenCalled();
  });
});

describe("a stream that fails", () => {
  it("falls back only after 3 failures in a row, and stops reading once a stream is accepted", async () => {
    h.watch("fail-3");
    await h.settled();
    h.server.lastStream().refuse(500);
    await h.advance(1_000);
    h.server.lastStream().refuse(500);
    await h.advance(2_000);
    expect(h.server.latestReads).toEqual([]);
    h.server.lastStream().refuse(500);
    await h.settle();
    expect(h.server.latestReads).toEqual(["fail-3"]);

    await h.advance(4_000);
    await h.accept();
    // Past the 30 s period of a fallback read, and short of the 40 s after which a silent stream counts as dropped.
    await h.advance(39_000);
    expect(h.server.latestReads).toEqual(["fail-3"]);
  });
});

describe("an answer that is not an event stream", () => {
  it("counts as a failure, as a page served in its place would", async () => {
    h.watch("html");
    await h.settled();
    for (const wait of [1_000, 2_000, 4_000]) {
      h.server.lastStream().refuse(200, { "Content-Type": "text/html" });
      await h.advance(wait);
    }
    expect(h.server.latestReads).toEqual(["html"]);
  });
});

describe("a refused stream (429)", () => {
  it("waits as long as the server says, counts no failure, and says updates are delayed until one is accepted", async () => {
    h.watch("refused-429");
    await h.settled();
    for (let attempt = 0; attempt < 4; attempt++) {
      h.server.lastStream().refuse(429, { "Retry-After": "30" });
      await h.advance(29_999);
      expect(h.server.streams).toHaveLength(attempt + 1);
      await h.advance(1);
    }
    expect(h.server.latestReads).toEqual([]);
    expect(areUpdatesDelayed()).toBe(true);
    await h.accept();
    expect(areUpdatesDelayed()).toBe(false);
  });

  it("says nothing for a refusal that is over within 3 s", async () => {
    h.watch("refused-short");
    await h.settled();
    h.server.lastStream().refuse(429, { "Retry-After": "1" });
    await h.advance(1_000);
    await h.accept();
    await h.advance(10_000);
    expect(areUpdatesDelayed()).toBe(false);
  });
});
