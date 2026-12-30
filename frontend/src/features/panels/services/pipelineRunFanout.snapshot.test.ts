import { runReadGet } from "../../../services/runReadBatch";
import { currentGeneration, registerOutputPipeline } from "../state/outputFreshness";
import { runStreamHarness } from "../test/runStreamHarness";
import { getObservedRunId } from "./pipelineRunFanout";

// HEL-2276 D8/D9: what the snapshot a stream opens with counts as news, and how announcements are joined. (HEL-1174's
// reconnect gap and HEL-1392's run baseline are checked in the `scopedRefetch`, `remount` and `streamGap` specs.)

const h = runStreamHarness();

describe("first sight of a pipeline, by the age of its run (D8)", () => {
  it.each([
    ["ended just after the page began to watch", -100, 1],
    ["ended 2.9 s before", 2_900, 1],
    ["ended 3.1 s before", 3_100, 0],
  ])("a run that %s", async (_name, before, told) => {
    const id = `age${before}`;
    h.server.record(id, "r1", "succeeded", Date.now() - before);
    const watched = h.watch(id);
    await h.settled(); // the settling wait does not count against the run
    await h.accept();
    await h.advance(2_000);
    expect(watched.told).toHaveBeenCalledTimes(told);
  });

  it("does not depend on how long the stream takes to open", async () => {
    h.server.record("slow-open", "r1", "succeeded", Date.now() - 2_000);
    const watched = h.watch("slow-open");
    await h.advance(30_000);
    await h.accept();
    await h.advance(2_000);
    expect(watched.told).toHaveBeenCalledTimes(1);
  });
});

describe("a success followed by a failed or dry run is not hidden (D8)", () => {
  it.each(["failed", "dry_run"] as const)(
    "both finished while there was no stream (%s)",
    async (later) => {
      const id = `hidden-${later}`;
      const { told } = await h.open(id);
      await h.run(id, "r1");
      await h.pastTheGap();
      h.server.lastStream().close();
      h.server.record(id, "s2", "succeeded", Date.now());
      h.server.record(id, "f3", later, Date.now() + 1);
      await h.advance(1_000);
      await h.accept();
      await h.advance(2_000);
      expect(told).toHaveBeenCalledTimes(2);
    },
  );

  it("also when the later run is already known, from a read while there was no stream", async () => {
    const id = "hidden-known";
    h.server.oldServer = true; // only its read names the newest run alone
    const { told, terminal } = await h.open(id);
    await h.run(id, "r1");
    await h.pastTheGap();
    h.server.lastStream().close();
    h.server.record(id, "s2", "succeeded", Date.now());
    h.server.record(id, "f3", "failed", Date.now() + 1);
    await h.advance(1_000);
    for (const wait of [2_000, 4_000]) {
      h.server.lastStream().refuse();
      await h.advance(wait);
    }
    h.server.lastStream().refuse(); // the third failure: the latest run is read
    await h.settle();
    expect(h.server.latestReads).toEqual([id]);
    expect(terminal).toHaveBeenCalledTimes(2); // r1, then the failed run from the read
    expect(told).toHaveBeenCalledTimes(1);

    await h.advance(8_000);
    await h.accept();
    await h.advance(2_000);
    expect(told).toHaveBeenCalledTimes(2);
  });

  it("also when the later run's event overtook it", async () => {
    const id = "hidden-overlap";
    const { told } = await h.open(id);
    await h.run(id, "r1");
    await h.pastTheGap();
    // s2 ended first but stores its rows longer: the dry run's event arrives, then the stream drops.
    h.server.record(id, "s2", "succeeded", Date.now());
    await h.advance(10);
    await h.run(id, "d3", "dry_run");
    h.server.lastStream().close();
    await h.advance(1_000);
    await h.accept();
    await h.advance(2_000);
    expect(told).toHaveBeenCalledTimes(2);
  });
});

describe("the order of a snapshot's runs (D8)", () => {
  it("leaves the newest run as the one known last, whatever order the server names them in", async () => {
    const id = "order";
    h.server.record(id, "older", "succeeded", Date.now() - 700_000);
    h.server.record(id, "newer", "failed", Date.now() - 600_000);
    await h.open(id); // both adopted, silently
    h.server.lastStream().raw(
      `event: latest-runs\ndata: ${JSON.stringify({
        pipelines: [
          {
            pipelineId: id,
            runs: [
              { runId: "newer", status: "failed", ageMs: 600_000 },
              { runId: "older", status: "succeeded", ageMs: 700_000 },
            ],
          },
        ],
      })}\n\n`,
    );
    await h.settle();
    expect(getObservedRunId(id)).toBe("newer");
  });
});

describe("joined announcements (D9)", () => {
  it("announces a run that waits at the gate once, though the next snapshot names it", async () => {
    const id = "at-gate";
    const { told } = await h.open(id);
    await h.run(id, "r1");
    await h.advance(500);
    await h.run(id, "r2"); // waits: 1.5 s of the gap are left
    h.server.lastStream().close();
    await h.advance(1_000);
    await h.accept(); // names r2, which still waits
    await h.advance(20_000);
    expect(told).toHaveBeenCalledTimes(2);
  });

  it("starts the next refresh no sooner than 2 s after the last, telling everything that waits together", async () => {
    const a = h.watch("join-a");
    const b = h.watch("join-b");
    const c = h.watch("join-c");
    await h.settled();
    await h.accept();
    await h.run("join-a", "a1");
    expect(a.told).toHaveBeenCalledTimes(1);
    await h.advance(100);
    await h.run("join-b", "b1");
    await h.run("join-c", "c1");
    await h.advance(1_899);
    expect([b.told.mock.calls.length, c.told.mock.calls.length]).toEqual([0, 0]);
    await h.advance(1);
    expect([b.told.mock.calls.length, c.told.mock.calls.length]).toEqual([1, 1]);
  });

  it("waits for the last refresh's joint reads, but no longer than 10 s", async () => {
    const id = "slow-read";
    const watched = await h.open(id);
    const realStream = h.server.fetch;
    // The joint read the first refresh starts is never answered.
    global.fetch = jest.fn((url: string, init: RequestInit) =>
      String(url).endsWith("/api/run-reads") ? new Promise(() => {}) : realStream(url, init),
    ) as unknown as typeof fetch;
    watched.told.mockImplementationOnce(() => {
      void runReadGet(
        { kind: "output", outputId: "o" },
        () => Promise.resolve(null),
        (body) => body,
        true,
      ).catch(() => undefined);
    });
    await h.run(id, "r1");
    await h.advance(100); // the batch is sent
    await h.run(id, "r2");
    await h.advance(9_800);
    expect(watched.told).toHaveBeenCalledTimes(1);
    await h.advance(200);
    expect(watched.told).toHaveBeenCalledTimes(2);
  });

  it("tells a run that waited, on return, when the user left before it was announced", async () => {
    const first = await h.open("left-waiting");
    await h.run("left-waiting", "r1");
    await h.run("left-waiting", "r2");
    first.leave();
    await h.advance(10_000);
    expect(first.told).toHaveBeenCalledTimes(1);
    const { told } = await h.open("left-waiting");
    await h.advance(2_000);
    expect(told).toHaveBeenCalledTimes(1);
  });

  it("invalidates every waiting pipeline before any listener is told", async () => {
    registerOutputPipeline("out-a", "first-a");
    registerOutputPipeline("out-b", "first-b");
    const a = h.watch("first-a");
    h.watch("first-b");
    await h.settled();
    await h.accept();
    const before = currentGeneration("out-b");
    let seenByA = before;
    a.told.mockImplementation(() => (seenByA = currentGeneration("out-b")));
    h.server
      .lastStream()
      .raw(
        ["first-a", "first-b"]
          .map(
            (pipelineId) =>
              `event: run-status\ndata: {"pipelineId":"${pipelineId}","status":"succeeded","runId":"${pipelineId}-1"}\n\n`,
          )
          .join(""),
      );
    await h.settle();
    expect(seenByA).toBeGreaterThan(before);
  });
});
