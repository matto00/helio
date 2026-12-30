import { runSessionResets } from "../../../shared/session/sessionReset";
import { LONG_AGO, runStreamHarness } from "../test/runStreamHarness";

// The page remembers for the visit that the run stream does not get through: what teaches it, what does not, what it
// does then, and how it comes back. A "dashboard" here is a set of watched pipelines.

const h = runStreamHarness();
const HEADERS_ONLY = { "Content-Type": "text/event-stream" };

let dashboard: Array<() => void> = [];
let visits = 0;
afterEach(() => (dashboard = []));

/** Leaves what is watched and watches another pipeline, as a switch of dashboards does; past the settling wait. */
async function openDashboard(id = `dash-${++visits}`) {
  dashboard.forEach((leave) => leave());
  h.server.record(id, `${id}-r0`, "succeeded", LONG_AGO());
  const watched = h.watch(id);
  dashboard = [watched.leave];
  await h.settled();
  return { ...watched, id };
}

/** True when the next dashboard starts by reading latest runs, without waiting for its stream. */
async function nextStartsReading() {
  const { id } = await openDashboard();
  return h.server.latestReads.includes(id);
}

/** The newest opening is never answered: the page gives it up at 25 s. */
const heldToTheLimit = () => h.advance(25_000);
/** The newest opening is answered after `ms` with `status`. */
async function answeredAfter(ms: number, status: number, headers: Record<string, string> = {}) {
  await h.advance(ms);
  h.server.lastStream().refuse(status, headers);
  await h.settle();
}
const backoff = (attempt: number) => h.advance(1_000 * 2 ** attempt);

/** Three held openings on one dashboard. */
async function learn() {
  const first = await openDashboard();
  await heldToTheLimit();
  await backoff(0);
  await heldToTheLimit();
  await backoff(1);
  await heldToTheLimit();
  return first;
}

/** Two held openings; the third is due. */
async function twoHeld() {
  await openDashboard();
  await heldToTheLimit();
  await backoff(0);
  await heldToTheLimit();
  await backoff(1);
}

describe("what the page remembers", () => {
  it("starts the next dashboard by reading latest runs, and shows its runs within 30 s", async () => {
    await learn();
    const second = await openDashboard();
    expect(h.server.latestReads).toContain(second.id);
    await h.advance(5_000);
    h.server.record(second.id, "new");
    await h.advance(31_000);
    expect(second.told).toHaveBeenCalledTimes(1);
  });

  it("carries the count from one dashboard to the next", async () => {
    await openDashboard();
    await heldToTheLimit();
    await backoff(0);
    await heldToTheLimit();
    const second = await openDashboard();
    expect(h.server.latestReads).not.toContain(second.id);
    await heldToTheLimit();
    expect(h.server.latestReads).toContain(second.id);
  });

  it("counts an opening the user moved on from after 10 s or more", async () => {
    await twoHeld();
    await h.advance(12_000);
    expect(await nextStartsReading()).toBe(true);
  });

  it("counts a 504 that came after 12 s", async () => {
    await openDashboard();
    for (const attempt of [0, 1, 2]) {
      await answeredAfter(12_000, 504);
      if (attempt < 2) await backoff(attempt);
    }
    expect(await nextStartsReading()).toBe(true);
  });

  it("counts a stream that was opened and said nothing", async () => {
    await openDashboard();
    for (const attempt of [0, 1, 2]) {
      await answeredAfter(0, 200, HEADERS_ONLY);
      await heldToTheLimit();
      if (attempt < 2) await backoff(attempt);
    }
    expect(await nextStartsReading()).toBe(true);
  });

  it("counts connections opened together (over 100 pipelines) as one round", async () => {
    const watched = Array.from({ length: 101 }, (_, i) => h.watch(`wide-${i}`));
    dashboard = watched.map((w) => w.leave);
    await h.settled();
    await heldToTheLimit();
    await backoff(0);
    await heldToTheLimit();
    expect(await nextStartsReading()).toBe(false);
  });
});

describe("what does not teach the page", () => {
  it("one opening that is held", async () => {
    await openDashboard();
    await heldToTheLimit();
    expect(await nextStartsReading()).toBe(false);
  });

  it("three quick failures, as a server restart gives", async () => {
    await openDashboard();
    for (const attempt of [0, 1, 2]) {
      await answeredAfter(500, 502);
      if (attempt < 2) await backoff(attempt);
    }
    expect(await nextStartsReading()).toBe(false);
  });

  it("openings while the browser is offline", async () => {
    jest.spyOn(window.navigator, "onLine", "get").mockReturnValue(false);
    await learn();
    expect(await nextStartsReading()).toBe(false);
  });

  it("an opening the computer slept through, which also starts the count anew", async () => {
    await twoHeld();
    await h.advance(10_000);
    jest.setSystemTime(Date.now() + 3_600_000);
    await h.advance(15_000);
    await backoff(2);
    await heldToTheLimit();
    expect(await nextStartsReading()).toBe(false);
  });

  it.each([
    ["an ended session (401)", 401, {}],
    ["a 503", 503, {}],
    ["a server error (500)", 500, {}],
    ["a page served in the stream's place", 200, { "Content-Type": "text/html" }],
  ])("%s after 12 s, which starts the count anew", async (_name, status, headers) => {
    await twoHeld();
    await answeredAfter(12_000, status, headers);
    await backoff(2);
    await heldToTheLimit();
    expect(await nextStartsReading()).toBe(false);
  });

  it("a refusal for too many streams (429), which leaves the count as it is", async () => {
    await openDashboard();
    for (let i = 0; i < 3; i++) {
      await answeredAfter(12_000, 429, { "Retry-After": "1" });
      await h.advance(1_000);
    }
    expect(h.server.latestReads).toEqual([]);
    await heldToTheLimit();
    await backoff(0);
    await heldToTheLimit();
    await backoff(1);
    await answeredAfter(12_000, 429, { "Retry-After": "1" });
    await h.advance(1_000);
    await heldToTheLimit();
    expect(await nextStartsReading()).toBe(true);
  });

  it("connections lost quickly on a working page, as a short network break gives", async () => {
    await openDashboard();
    await h.accept();
    h.server.lastStream().drop();
    await h.settle();
    for (const attempt of [0, 1, 2, 3]) {
      await backoff(attempt);
      await h.advance(300);
      h.server.lastStream().fail();
      await h.settle();
    }
    expect(h.server.streams).toHaveLength(5);
    expect(await nextStartsReading()).toBe(false);
  });

  it("a dashboard left within 10 s, which leaves the count as it is", async () => {
    await twoHeld();
    await h.advance(5_000);
    await openDashboard();
    await heldToTheLimit();
    expect(await nextStartsReading()).toBe(true);
  });

  it("dashboards left within 10 s", async () => {
    for (let i = 0; i < 6; i++) {
      await openDashboard();
      await h.advance(9_000);
    }
    expect(await nextStartsReading()).toBe(false);
  });

  it("a working stream: the next dashboard asks only for its stream", async () => {
    await openDashboard();
    await h.accept();
    await openDashboard();
    await h.settle();
    expect(h.server.streams).toHaveLength(2);
    expect(h.server.latestReads).toEqual([]);
  });
});

describe("while the page remembers", () => {
  it("tries the stream again 30 s after the last try ended, also across dashboards", async () => {
    await learn();
    await h.advance(10_000);
    await openDashboard();
    expect(h.server.streams).toHaveLength(3);
    await h.advance(19_800);
    expect(h.server.streams).toHaveLength(3);
    await h.advance(200);
    expect(h.server.streams).toHaveLength(4);
  });

  it("opens few streams when dashboards are switched quickly", async () => {
    await learn();
    for (let i = 0; i < 60; i++) {
      await openDashboard();
      await h.advance(4_850);
    }
    const tried = h.server.streams.length - 3;
    expect(tried).toBeGreaterThan(0);
    expect(tried).toBeLessThanOrEqual(10);
  });

  it("tries at once when the browser is online again, at most every 5 s", async () => {
    await learn();
    await h.advance(10_000);
    window.dispatchEvent(new Event("online"));
    await h.settle();
    expect(h.server.streams).toHaveLength(4);
    await answeredAfter(1_000, 503);
    window.dispatchEvent(new Event("online"));
    await h.settle();
    expect(h.server.streams).toHaveLength(4);
    await h.advance(4_000);
    window.dispatchEvent(new Event("online"));
    await h.settle();
    expect(h.server.streams).toHaveLength(5);
  });

  it("goes on reading when a dashboard is left and returned to within the settling wait", async () => {
    const first = await learn();
    const reads = h.server.latestReads.length;
    first.leave();
    await h.advance(20);
    h.watch(first.id);
    await h.settled();
    expect(h.server.latestReads.length).toBeGreaterThan(reads);
  });
});

describe("when the page forgets", () => {
  it("returns to the stream at the first whole first message", async () => {
    await learn();
    await h.advance(30_000);
    await h.accept();
    const reads = h.server.latestReads.length;
    await h.advance(39_000);
    expect(h.server.latestReads).toHaveLength(reads);
    expect(await nextStartsReading()).toBe(false);
  });

  it("forgets at sign-out, so the next account starts as on a first visit", async () => {
    await learn();
    dashboard.forEach((leave) => leave());
    runSessionResets();
    expect(await nextStartsReading()).toBe(false);
  });

  it("does nothing on `online` when nothing is remembered", async () => {
    await openDashboard();
    await heldToTheLimit();
    window.dispatchEvent(new Event("online"));
    await h.settle();
    expect(h.server.streams).toHaveLength(1);
  });
});
