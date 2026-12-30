import { LONG_AGO, runStreamHarness } from "../test/runStreamHarness";

// HEL-2276 D8: a stream that something on the way swallows or holds back (a proxy that passes an answer on only when it
// has all of it, or only in full blocks). The page must not wait on it for good, and must not lose a run meanwhile.

const h = runStreamHarness();
const HEADERS_ONLY = { "Content-Type": "text/event-stream" };

it("asks again when a stream is never answered", async () => {
  h.watch("never-answered");
  await h.settled();
  await h.advance(45_000);
  expect(h.server.streams.length).toBeGreaterThan(1);
});

it("reads latest runs after 3 streams in a row were opened but never said anything", async () => {
  const { told } = h.watch("held-back");
  await h.settled();
  for (let attempt = 0; attempt < 4; attempt++) {
    h.server.lastStream().refuse(200, HEADERS_ONLY);
    await h.advance(50_000);
  }
  expect(h.server.latestReads).toContain("held-back");
  h.server.record("held-back", "r1");
  await h.advance(35_000);
  expect(told).toHaveBeenCalledTimes(1);
});

/** The server's headers, with no byte of the body yet. */
async function answerHeadersOnly() {
  h.server.lastStream().refuse(200, HEADERS_ONLY);
  await h.settle();
}

/** Text of the answer, as it comes through. */
async function arrives(text: string) {
  h.server.lastStream().raw(text);
  await h.settle();
}

const latestRuns = (pipelineId: string, runIds: string[]) =>
  `event: latest-runs\ndata: ${JSON.stringify({
    pipelines: [
      { pipelineId, runs: runIds.map((runId) => ({ runId, status: "succeeded", ageMs: 100 })) },
    ],
  })}\n\n`;

it("counts a stream as accepted at its first complete message, not at its headers or a comment", async () => {
  await h.open("p");
  h.watch("q");
  await h.settled();
  await answerHeadersOnly();
  await arrives(":\n\n");
  expect(h.server.streams[0].aborted()).toBe(false);
  await arrives(latestRuns("p", []));
  expect(h.server.streams[0].aborted()).toBe(true);
});

const RENEWALS: [string, () => Promise<void>][] = [
  [
    "the server's reopen",
    async () => {
      h.server.lastStream().raw("event: reopen\ndata: {}\n\n");
      await h.settle();
    },
  ],
  [
    "a changed set of pipelines",
    async () => {
      h.watch("added");
      await h.settled();
    },
  ],
];

it.each(RENEWALS)(
  "on %s keeps hearing the old stream while the next one is slow to speak, losing and repeating nothing",
  async (_, renew) => {
    const { told } = await h.open("p");
    await renew();
    const [old] = h.server.streams;
    await answerHeadersOnly();
    await h.advance(10_000);

    h.server.record("p", "r1");
    old.push("p", "succeeded", "r1");
    await h.settle();
    expect(told).toHaveBeenCalledTimes(1);
    expect(old.aborted()).toBe(false);

    await arrives(":\n\n");
    expect(old.aborted()).toBe(false);
    h.server.record("p", "r2"); // ends where no stream says so but the new one's snapshot
    await arrives(latestRuns("p", ["r1", "r2"]));
    expect(old.aborted()).toBe(true);
    await h.advance(10_000);
    expect(told).toHaveBeenCalledTimes(2);
    expect(h.server.streams).toHaveLength(2);
    expect(h.server.latestReads).toEqual([]);
  },
);

it("takes a first message after 20 s as a slow connection, not a failure", async () => {
  h.watch("slow");
  await h.settled();
  await h.advance(20_000);
  await h.accept();
  await h.advance(30_000);
  expect(h.server.streams).toHaveLength(1);
  expect(h.server.latestReads).toEqual([]);
});

/** Three streams that are never answered, so the fallback is on. */
async function fallBack(id: string) {
  const watched = h.watch(id);
  await h.settled();
  await h.advance(25_000 + 1_000 + 25_000 + 2_000 + 25_000);
  expect(h.server.latestReads).toEqual([id]);
  return watched;
}

it("keeps trying after it has fallen back, and stops reading latest runs at the first complete message", async () => {
  await fallBack("back");
  await h.advance(30_000); // the stream is remembered as not getting through: the next try waits
  expect(h.server.streams).toHaveLength(4);
  await answerHeadersOnly();
  await arrives(latestRuns("back", []));
  const reads = h.server.latestReads.length;
  await h.advance(39_000);
  expect(h.server.latestReads).toHaveLength(reads);
});

it("goes on reading latest runs when its next stream is refused for too many open", async () => {
  await fallBack("full");
  await h.advance(30_000);
  expect(h.server.streams).toHaveLength(4);
  h.server.lastStream().refuse(429, { "Retry-After": "30" });
  const reads = h.server.latestReads.length;
  await h.advance(29_000);
  await h.advance(32_000);
  expect(h.server.latestReads.length).toBeGreaterThan(reads);
});

/** Three openings, each answered with headers and then only what `dribble` lets through within the limit. */
async function threeStreamsThat(dribble: () => Promise<void>) {
  for (let attempt = 0; attempt < 3; attempt++) {
    await answerHeadersOnly();
    await dribble(); // 24 s
    await h.advance(1_000 + 1_000 * 2 ** attempt); // the limit, then the backoff
  }
}

it("is not satisfied by single bytes that never complete a message", async () => {
  h.watch("trickle");
  await h.settled();
  await threeStreamsThat(async () => {
    for (let i = 0; i < 3; i++) {
      await h.advance(8_000);
      await arrives(":\n\n");
    }
  });
  expect(h.server.latestReads).toContain("trickle");
});

it("is not satisfied by the first part of a snapshot, as a proxy that passes full blocks would give", async () => {
  h.watch("half");
  await h.settled();
  await threeStreamsThat(async () => {
    await arrives(latestRuns("half", ["r1"]).slice(0, 60));
    await h.advance(24_000);
  });
  expect(h.server.latestReads).toContain("half");
});

it("accepts a 100-pipeline snapshot that takes 24 s to come through, and keeps the stream while it is quiet", async () => {
  const ids = Array.from({ length: 100 }, (_, i) => `0f0e0d0c-0b0a-4988-8766-55443322${1000 + i}`);
  ids.forEach((id) => h.watch(id));
  await h.settled();
  await answerHeadersOnly();
  const frame = `event: latest-runs\ndata: ${JSON.stringify({
    pipelines: ids.map((pipelineId) => ({
      pipelineId,
      runs: [1, 2].map((n) => ({
        runId: `${pipelineId}-${n}`,
        status: "succeeded",
        ageMs: 600000,
      })),
    })),
  })}\n\n`;
  expect(frame.length).toBeGreaterThan(18_000);
  for (let i = 0; i < 24; i++) {
    await h.advance(1_000);
    await arrives(
      frame.slice((i * frame.length) / 24, i === 23 ? undefined : ((i + 1) * frame.length) / 24),
    );
  }
  for (let i = 0; i < 4; i++) {
    await h.advance(15_000);
    await arrives(":\n\n");
  }
  expect(h.server.streams).toHaveLength(1);
  expect(h.server.streams[0].aborted()).toBe(false);
  expect(h.server.latestReads).toEqual([]);
});

// HEL-2276 D8: what the fallback finds when it first looks, long after the cards made their first read.
it("tells of a run that ended before the fallback's first read", async () => {
  h.server.record("early", "r0", "succeeded", LONG_AGO());
  const { told } = h.watch("early");
  await h.settled();
  await h.advance(5_000);
  h.server.record("early", "r1");
  await h.advance(25_000 + 1_000 + 25_000 + 2_000 + 25_000);
  expect(h.server.latestReads.length).toBeGreaterThan(0);
  await h.advance(120_000);
  // Once from the read, and once more at the next one in case the rows were still being stored.
  expect(told).toHaveBeenCalledTimes(2);
});

// What a proxy that never closes its side towards the server leaves open there: the server ends a stream at 270 s, and
// an account may hold 20.
it("asks for no more than 8 unanswered streams in the 270 s the server keeps one", async () => {
  h.watch("places");
  await h.settled();
  await h.advance(269_000);
  expect(h.server.streams).toHaveLength(6);
  await h.advance(270_000);
  expect(h.server.streams.length - 6).toBeLessThanOrEqual(5);
});
