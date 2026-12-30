import { act } from "@testing-library/react";

import { setDashboardOpening } from "../../../../services/openingReads";
import { httpClient } from "../../../../services/httpClient";
import { resetRunReadBatch } from "../../../../services/runReadBatch";
import {
  DESKTOP_WIDTH,
  PANELS,
  PHONE_WIDTH,
  OUTPUTS,
  renderGridAt,
} from "../../../../test/remountFixtures";
import { createRunReadsMock } from "../../../../test/runReadsMock";
import { resetOutputFreshness } from "../../state/outputFreshness";
import { createRunStreamServer } from "../../test/runStreamMock";

// HEL-2276 D10: the dashboard's cards join their first reads, on the desktop grid and the phone stack, and a return
// within 30 s reads nothing again. Only the wire is faked.

jest.mock("../../hooks/usePanelPolling", () => ({ usePanelPolling: jest.fn() }));
jest.mock("../../../../services/httpClient", () => ({
  httpClient: { get: jest.fn(), post: jest.fn(), patch: jest.fn(), delete: jest.fn() },
}));

const get = jest.mocked(httpClient.get);
const realFetch = global.fetch;
let joint: ReturnType<typeof createRunReadsMock>;

beforeEach(() => {
  jest.useFakeTimers();
  joint = createRunReadsMock();
  const stream = createRunStreamServer();
  global.fetch = jest.fn((url: string, init: RequestInit) =>
    String(url).endsWith("/api/run-reads") ? joint.fetch(url, init) : stream.fetch(url, init),
  ) as unknown as typeof fetch;
  get.mockReset();
  get.mockImplementation((url: string) => {
    const [, , , id, what] = String(url).split("/");
    if (what === "panel-status") return Promise.resolve({ data: { items: [] } });
    if (what === "rows") {
      return Promise.resolve({
        data: {
          items: [{ region: "East", revenue: 1 }],
          total: 1,
          offset: 0,
          limit: 200,
          materialized: true,
        },
      });
    }
    return Promise.resolve({ data: what === undefined ? OUTPUTS[id] : { current: null } });
  });
});

afterEach(() => {
  resetRunReadBatch();
  resetOutputFreshness();
  global.fetch = realFetch;
  jest.useRealTimers();
});

const advance = (ms: number) => act(() => jest.advanceTimersByTimeAsync(ms));
const metadataSingles = () =>
  get.mock.calls.map(([url]) => String(url)).filter((url) => /^\/api\/outputs\/[^/]+$/.test(url));

async function answerJoint() {
  await act(async () => {
    joint.requests.forEach((request) =>
      request.answer(
        request.reads.map((read, i) => [
          i,
          200,
          read.kind === "output" ? OUTPUTS[read.outputId] : { current: null },
        ]),
      ),
    );
    await jest.advanceTimersByTimeAsync(0);
  });
}

it.each([
  ["desktop grid", DESKTOP_WIDTH],
  ["phone stack", PHONE_WIDTH],
])("%s: joins the metadata reads, and a return within 30 s reads nothing", async (_, width) => {
  setDashboardOpening(true);
  const first = renderGridAt(width, PANELS, "/");
  await advance(50);
  expect(joint.requests.map((r) => r.reads.map((read) => read.kind))).toEqual([
    PANELS.map(() => "output"),
  ]);
  expect(metadataSingles()).toEqual([]);
  await answerJoint();
  await advance(500);
  await answerJoint();
  first.unmount();

  await advance(10_000);
  joint.requests.length = 0;
  get.mockClear();
  setDashboardOpening(true);
  renderGridAt(width, PANELS, "/");
  await advance(500);
  expect(joint.requests).toEqual([]);
  expect(metadataSingles()).toEqual([]);
});
