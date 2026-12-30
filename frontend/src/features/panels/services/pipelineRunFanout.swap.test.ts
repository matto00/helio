import { runStreamHarness } from "../test/runStreamHarness";

// HEL-2276: every card of a pipeline leaves and returns within the stream's settling wait (a window crossing the
// phone/desktop width does it in one step). Nothing that was waiting to be told may be lost.

const h = runStreamHarness();

/** Lets a new stream, if one was asked for, be accepted, then lets every wait run out. */
async function comeBack(id: string, gapMs: number) {
  const streams = h.server.streams.length;
  if (gapMs > 0) await h.advance(gapMs);
  const again = h.watch(id);
  await h.settled();
  if (h.server.streams.length > streams) await h.accept();
  await h.advance(20_000);
  return again;
}

const GAPS: [string, number][] = [
  ["in the same tick", 0],
  ["after 100 ms", 100],
];

describe.each(GAPS)("a leave and a return %s", (_, gap) => {
  it("keeps a run waiting at the gate", async () => {
    const id = `waiting-${gap}`;
    const first = await h.open(id);
    await h.run(id, "r1");
    await h.advance(300);
    await h.run(id, "r2"); // inside the 2 s gap: it waits
    expect(first.told).toHaveBeenCalledTimes(1);
    first.leave();

    const again = await comeBack(id, gap);
    expect(again.told).toHaveBeenCalledTimes(1);
  });

  it("keeps a success found in the snapshot, still waiting for its event", async () => {
    const id = `pending-${gap}`;
    const first = await h.open(id);
    await h.run(id, "r1");
    await h.pastTheGap();
    h.server.lastStream().close();
    h.server.record(id, "r2", "succeeded");
    await h.advance(1_300);
    await h.accept();
    await h.advance(500);
    first.leave();

    const again = await comeBack(id, gap);
    expect(again.told).toHaveBeenCalledTimes(1);
  });

  it("keeps a failed run found in the snapshot, still waiting at the gate", async () => {
    const id = `failed-${gap}`;
    const first = await h.open(id);
    await h.run(id, "r1");
    h.server.lastStream().close();
    h.server.record(id, "r2", "failed");
    await h.advance(1_000);
    await h.accept();
    expect(first.terminal).toHaveBeenCalledTimes(1); // r1 only: r2 waits
    first.leave();

    const again = await comeBack(id, gap);
    expect(again.terminal).toHaveBeenCalledTimes(1);
  });
});

it("a run that ends while nobody watches it, then a return before the stream is replaced, is told", async () => {
  const id = "unwatched";
  const first = await h.open(id);
  await h.run(id, "r1");
  await h.pastTheGap();
  first.leave();
  await h.run(id, "r2"); // the old stream is still open: the event finds nobody

  const again = await comeBack(id, 0);
  expect(again.told).toHaveBeenCalledTimes(1);
});
