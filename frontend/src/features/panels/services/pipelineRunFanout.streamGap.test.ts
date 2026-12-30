import { LONG_AGO, runStreamHarness } from "../test/runStreamHarness";

// HEL-2269 -- events are not replayed, so a run that ends while the stream is opening is only in the run record, which
// the stream sends first. The mock controls the order: when the stream is accepted, and when (or whether) an event is sent.

const h = runStreamHarness();

/** Past the wait for a run's own event. */
const pastTheWait = () => h.advance(2_500);

describe("a run that ends while the stream is opening (G1)", () => {
  it("first connect: the listener is told once", async () => {
    h.server.record("gap-first", "run-1", "succeeded", LONG_AGO());
    const { told } = h.watch("gap-first");
    await h.settled();

    h.server.record("gap-first", "run-2");
    await h.accept();
    await pastTheWait();

    expect(told).toHaveBeenCalledTimes(1);
  });

  it("reconnect: the listener is told once about the new run", async () => {
    const { told } = await h.open("gap-reconnect");
    await h.run("gap-reconnect", "run-1");
    expect(told).toHaveBeenCalledTimes(1);
    h.server.lastStream().close();
    await h.advance(1_000);

    h.server.record("gap-reconnect", "run-2");
    await h.accept();
    await pastTheWait();

    expect(told).toHaveBeenCalledTimes(2);
  });

  it.each([
    ["no run at all", null],
    ["a run still in progress", "running" as const],
  ])("first ever run, when the watching began there was %s: told once", async (_name, before) => {
    const id = `gap-ever-${before === null ? "none" : "running"}`;
    if (before !== null) h.server.record(id, "run-1", before);
    const { told } = h.watch(id);
    await h.settled();

    h.server.record(id, "run-1");
    await h.accept();
    await pastTheWait();

    expect(told).toHaveBeenCalledTimes(1);
  });
});

describe("a run that was only adopted on the first connect", () => {
  it("is announced when its own event arrives later", async () => {
    h.server.record("gap-adopted", "run-1", "succeeded", LONG_AGO());
    const { told } = await h.open("gap-adopted");
    expect(told).not.toHaveBeenCalled();

    h.server.lastStream().push("gap-adopted", "succeeded", "run-1");
    await h.settle();

    expect(told).toHaveBeenCalledTimes(1);
  });
});
