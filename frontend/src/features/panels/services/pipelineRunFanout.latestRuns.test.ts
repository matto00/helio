import { LONG_AGO, runStreamHarness } from "../test/runStreamHarness";

// What the page makes of `runs/latest` while it has no stream: no succeeded run may be hidden by what follows it, and a
// run whose rows were still being stored is told once more, since no event can say when they are stored.

const h = runStreamHarness();

/** A watched pipeline whose stream an older server refuses, so `runs/latest` is read at once and every 30 s. */
async function unstreamed(id: string) {
  const watched = h.watch(id);
  await h.settled();
  h.server.lastStream().refuse(404);
  await h.settle();
  return watched;
}

/** Past the next read, and past the 2 s wait for an event. */
const nextRead = () => h.advance(32_000);

describe("a success followed by something else before the next look", () => {
  const followers: [string, (id: string) => void][] = [
    ["a failed run", (id) => h.server.record(id, "next", "failed", Date.now() + 1)],
    ["a dry run", (id) => h.server.record(id, "next", "dry_run", Date.now() + 1)],
    ["a run still in progress", (id) => h.server.record(id, "next", "running")],
  ];

  it.each(followers)("is shown behind %s", async (name, follow) => {
    const id = `behind ${name}`;
    h.server.record(id, "r0", "succeeded", LONG_AGO());
    const { told } = await unstreamed(id);
    h.server.record(id, "r1");
    follow(id);
    await nextRead();
    expect(told).toHaveBeenCalledTimes(1);
  });

  it("is shown when it started first and ended after a newer run had failed", async () => {
    h.server.record("overlap", "r0", "succeeded", LONG_AGO());
    const { told } = await unstreamed("overlap");
    h.server.record("overlap", "slow", "running");
    h.server.record("overlap", "quick", "failed");
    await h.advance(5_000);
    h.server.finish("overlap", "slow");
    await nextRead();
    expect(told).toHaveBeenCalledTimes(1);
  });

  it("is shown each time on a pipeline that runs every 60 s and is busy for 50", async () => {
    h.server.record("busy", "r0", "succeeded", LONG_AGO());
    const { told } = await unstreamed("busy");
    h.server.record("busy", "run-1", "running");
    // Reads fall every 30 s from here: the run ends at 45 s, so none of them falls in the 10 s it is idle.
    await h.advance(45_000);
    for (let n = 1; n <= 10; n++) {
      h.server.finish("busy", `run-${n}`);
      const before = told.mock.calls.length;
      await h.advance(10_000);
      h.server.record("busy", `run-${n + 1}`, "running");
      await h.advance(25_000);
      expect(told.mock.calls.length).toBeGreaterThan(before); // this run, within 35 s of ending
      await h.advance(25_000);
    }
  });
});

describe("rows that are stored after the run says it succeeded", () => {
  it("are asked for once more at the next look, and not again", async () => {
    h.server.record("late", "r0", "succeeded", LONG_AGO());
    const { told } = await unstreamed("late");
    h.server.record("late", "r1");
    await nextRead();
    expect(told).toHaveBeenCalledTimes(1);
    await nextRead();
    expect(told).toHaveBeenCalledTimes(2);
    await h.advance(120_000);
    expect(told).toHaveBeenCalledTimes(2);
  });

  it("are not asked for again once a newer run has succeeded", async () => {
    h.server.record("newer", "r0", "succeeded", LONG_AGO());
    const { told } = await unstreamed("newer");
    h.server.record("newer", "r1");
    await nextRead();
    h.server.record("newer", "r2");
    await nextRead();
    expect(told).toHaveBeenCalledTimes(2); // r1, then r2
    await nextRead();
    expect(told).toHaveBeenCalledTimes(3); // r2 once more
    await h.advance(120_000);
    expect(told).toHaveBeenCalledTimes(3);
  });

  it("are not asked for again after the run was told from its event", async () => {
    const { told } = await h.open("evented");
    await h.run("evented", "r1");
    expect(told).toHaveBeenCalledTimes(1);
    h.server.lastStream().close();
    await h.advance(1_000);
    h.server.lastStream().refuse(404);
    await h.advance(120_000);
    expect(h.server.latestReads.length).toBeGreaterThan(1);
    expect(told).toHaveBeenCalledTimes(1);
  });
});

describe("the first look at a pipeline without a stream", () => {
  it.each([
    ["ended 20 s before the page began to watch it", 20_000, 1],
    ["ended 40 s before", 40_000, 0],
  ])("a run that %s", async (name, before, times) => {
    h.server.record(name, "r1", "succeeded", Date.now() - before);
    h.server.record(name, "d2", "dry_run", Date.now() - before + 1);
    const { told } = await unstreamed(name);
    await h.advance(5_000);
    expect(told).toHaveBeenCalledTimes(times);
  });
});

describe("a server that does not name the finished runs", () => {
  it("is read by its newest run, as before, and nothing is told twice", async () => {
    h.server.oldServer = true;
    h.server.record("old", "r0", "succeeded", LONG_AGO());
    const { told } = await unstreamed("old");
    h.server.record("old", "r1");
    await nextRead();
    expect(told).toHaveBeenCalledTimes(1);
    await h.advance(120_000);
    expect(told).toHaveBeenCalledTimes(1);
  });
});
