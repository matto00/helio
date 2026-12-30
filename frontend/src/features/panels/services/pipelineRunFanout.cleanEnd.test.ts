import { runStreamHarness } from "../test/runStreamHarness";

// GUARD (HEL-1643): already-correct behaviour, locked so the dev-proxy abort fix and the editor hook's reconnect
// stay paired with a fanout that retries. A run stream that ENDS CLEANLY without saying so is a connection failure
// (design D6), not a normal reconnect: the fanout retries with bounded backoff.

const h = runStreamHarness();

describe("fanout: a clean non-terminal end is retried (GUARD, HEL-1643)", () => {
  it("reopens the stream after the 1 s backoff when it ends with no terminal event", async () => {
    await h.open("pipe-clean-end");

    h.server.lastStream().close();
    await h.advance(999);
    expect(h.server.streams).toHaveLength(1);
    await h.advance(1);
    expect(h.server.streams).toHaveLength(2);
  });
});
