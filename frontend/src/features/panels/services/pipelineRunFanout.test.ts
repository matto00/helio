import { resetOutputFreshness } from "../state/outputFreshness";
import { computeRetryDelayMs, subscribeToPipelineSucceeded } from "./pipelineRunFanout";
import { runStreamHarness } from "../test/runStreamHarness";

// HEL-1094 / HEL-2276: one stream carries every watched pipeline. When it is opened, kept, closed and retried.

const h = runStreamHarness();

describe("computeRetryDelayMs", () => {
  it("doubles from 1s and caps at 30s", () => {
    expect(computeRetryDelayMs(0)).toBe(1000);
    expect(computeRetryDelayMs(1)).toBe(2000);
    expect(computeRetryDelayMs(2)).toBe(4000);
    expect(computeRetryDelayMs(3)).toBe(8000);
    expect(computeRetryDelayMs(4)).toBe(16000);
    expect(computeRetryDelayMs(5)).toBe(30000);
    expect(computeRetryDelayMs(10)).toBe(30000);
  });
});

describe("subscribeToPipelineSucceeded — one connection per pipelineId (task 1.1)", () => {
  it("opens exactly one fetch for two concurrent subscribers to the same pipelineId", async () => {
    h.watch("pipe-1-1");
    h.watch("pipe-1-1");
    await h.settled();

    expect(h.server.fetch).toHaveBeenCalledTimes(1);
    expect(h.server.fetch).toHaveBeenCalledWith(
      "/api/run-events",
      expect.objectContaining({
        method: "POST",
        credentials: "include",
        body: JSON.stringify({ pipelineIds: ["pipe-1-1"] }),
      }),
    );
  });

  it("carries every watched pipeline on one stream, at most 100 ids each", async () => {
    for (let i = 0; i < 101; i++) h.watch(`many-${String(i).padStart(3, "0")}`);
    await h.settled();
    expect(h.server.streams.map((s) => s.ids.length)).toEqual([100, 1]);
  });
});

describe("the watched set settles before the stream is renewed (HEL-2276 D8)", () => {
  it("waits 150 ms without a change, at most 500 ms, and opens once", async () => {
    h.watch("settle-a");
    await h.advance(100);
    h.watch("settle-b");
    await h.advance(149);
    expect(h.server.streams).toHaveLength(0);
    await h.advance(1);
    expect(h.server.streams.map((s) => s.ids)).toEqual([["settle-a", "settle-b"]]);
    for (let i = 0; i < 6; i++) {
      h.watch(`settle-more-${i}`);
      await h.advance(100);
    }
    expect(h.server.streams).toHaveLength(2); // at 500 ms, though the set was still changing
  });

  it("closes the old stream only once the new one is accepted, and hears both until then", async () => {
    const a = await h.open("renew-a");
    const first = h.server.lastStream();
    h.watch("renew-b");
    await h.settled();
    expect(first.aborted()).toBe(false);
    first.push("renew-a", "succeeded", "a1");
    await h.settle();
    expect(a.told).toHaveBeenCalledTimes(1);

    await h.accept();
    expect(first.aborted()).toBe(true);
  });

  it("keeps the stream over a leave and return in one go, as a phone and desktop swap", async () => {
    const first = await h.open("swap");
    first.leave();
    h.watch("swap");
    await h.advance(10_000);
    expect(h.server.streams).toHaveLength(1);
    expect(h.server.lastStream().aborted()).toBe(false);
  });
});

describe("a session reset with cards still mounted (HEL-2276)", () => {
  it("closes the old stream and the one that was replacing it", async () => {
    await h.open("kept");
    h.watch("added");
    await h.settled(); // the next stream is asked for; the old one is still heard
    expect(h.server.streams.map((s) => s.aborted())).toEqual([false, false]);
    resetOutputFreshness();
    expect(h.server.streams.map((s) => s.aborted())).toEqual([true, true]);
  });

  it("asks for a stream again for what is still watched", async () => {
    await h.open("still-watched");
    resetOutputFreshness();
    await h.settled();
    expect(h.server.streams).toHaveLength(2);
    expect(h.server.lastStream().ids).toEqual(["still-watched"]);
  });
});

describe("subscribeToPipelineSucceeded — closes on last unsubscribe (task 1.2)", () => {
  it("aborts the connection and stops fetching once the last listener unsubscribes", async () => {
    const offOne = subscribeToPipelineSucceeded("pipe-1-2", jest.fn());
    const offTwo = subscribeToPipelineSucceeded("pipe-1-2", jest.fn());
    await h.settled();
    await h.accept();
    const stream = h.server.lastStream();

    offOne();
    await h.advance(1_000);
    expect(stream.aborted()).toBe(false);

    offTwo();
    await h.advance(150);
    expect(stream.aborted()).toBe(true);
    await h.advance(60_000);
    expect(h.server.fetch).toHaveBeenCalledTimes(1);
  });
});

describe("the stream stays open across runs (task 1.3)", () => {
  it("keeps listening after a succeeded event while a listener remains subscribed", async () => {
    const { told } = await h.open("pipe-1-3");
    await h.run("pipe-1-3", "r1");
    await h.pastTheGap();
    await h.run("pipe-1-3", "r2");
    expect(told).toHaveBeenCalledTimes(2);
    expect(h.server.streams).toHaveLength(1);
  });

  it("stops reconnecting once all listeners have unsubscribed", async () => {
    const watched = await h.open("pipe-1-3b");
    watched.leave();
    await h.run("pipe-1-3b", "r1");
    await h.advance(60_000);
    expect(watched.told).not.toHaveBeenCalled();
    expect(h.server.streams).toHaveLength(1);
  });
});

describe("subscribeToPipelineSucceeded — bounded backoff retry (task 1.4, design.md D6)", () => {
  it("retries once after the computed delay on a non-2xx connect failure, then resets on success", async () => {
    h.watch("pipe-1-4");
    await h.settled();
    h.server.lastStream().refuse(500);
    await h.settle();

    await h.advance(999);
    expect(h.server.streams).toHaveLength(1);
    await h.advance(1);
    expect(h.server.streams).toHaveLength(2);
    h.server.lastStream().refuse(500);
    await h.settle();
    await h.advance(1_999);
    expect(h.server.streams).toHaveLength(2);
    await h.advance(1);
    expect(h.server.streams).toHaveLength(3);
  });

  it("resets the attempt counter to 0 once a connection succeeds", async () => {
    h.watch("pipe-1-4b");
    await h.settled();
    h.server.lastStream().refuse(500);
    await h.advance(1_000);
    expect(h.server.streams).toHaveLength(2);
    await h.accept();

    h.server.lastStream().close();
    await h.advance(999);
    expect(h.server.streams).toHaveLength(2);
    await h.advance(1);
    expect(h.server.streams).toHaveLength(3);
  });

  it("adds up to 20 % of jitter to a wait", async () => {
    jest.spyOn(Math, "random").mockReturnValue(1);
    h.watch("pipe-jitter");
    await h.settled();
    h.server.lastStream().refuse(500);
    await h.advance(1_199);
    expect(h.server.streams).toHaveLength(1);
    await h.advance(1);
    expect(h.server.streams).toHaveLength(2);
  });

  it("opens again after 40 s without a byte, and not before", async () => {
    await h.open("pipe-silent");
    await h.advance(30_000);
    h.server.lastStream().raw(":\n\n"); // the server's 15 s comment keeps it alive
    await h.advance(39_999);
    expect(h.server.streams).toHaveLength(1);
    await h.advance(1 + 1_000);
    expect(h.server.streams).toHaveLength(2);
    expect(h.server.streams[0].aborted()).toBe(true);
  });

  it("opens the next stream on `reopen` and closes the old one once the new one is accepted", async () => {
    const { told } = await h.open("pipe-reopen");
    const first = h.server.lastStream();
    first.raw("event: reopen\ndata: {}\n\n");
    await h.settle();
    expect(h.server.streams).toHaveLength(2);
    expect(first.aborted()).toBe(false);

    h.server.record("pipe-reopen", "r1");
    first.push("pipe-reopen", "succeeded", "r1"); // on the old stream, and in the new one's snapshot
    await h.accept();
    await h.advance(5_000);

    expect(told).toHaveBeenCalledTimes(1);
    expect(first.aborted()).toBe(true);
  });
});

describe("subscribeToPipelineSucceeded — fan-out to multiple listeners (task 3.1, C5)", () => {
  it("delivers succeeded to two panels bound to the SAME pipeline from one connection", async () => {
    const panelA = h.watch("pipe-3-1");
    const panelB = h.watch("pipe-3-1");
    await h.settled();
    await h.accept();
    await h.run("pipe-3-1", "r1");

    expect(h.server.streams).toHaveLength(1);
    expect(panelA.told).toHaveBeenCalledTimes(1);
    expect(panelB.told).toHaveBeenCalledTimes(1);
  });
});
