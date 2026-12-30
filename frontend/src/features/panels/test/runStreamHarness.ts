// HEL-2276: the fake-clock setup the fan-out specs share: the stream mock, subscriptions that are left after each test,
// and the steps a test takes (the settling wait, accepting a stream, a run on the stream).

import {
  subscribeToPipelineSucceeded,
  subscribeToPipelineTerminal,
} from "../services/pipelineRunFanout";
import { resetOutputFreshness } from "../state/outputFreshness";
import { resetRunReadBatch } from "../../../services/runReadBatch";
import { createRunStreamServer, type RunStatus } from "./runStreamMock";

export function runStreamHarness() {
  const realFetch = global.fetch;
  let cleanups: Array<() => void> = [];
  const harness = {
    server: createRunStreamServer(),
    advance: (ms: number) => jest.advanceTimersByTimeAsync(ms),
    settle: () => jest.advanceTimersByTimeAsync(0),
    /** Past the settling wait, so a changed watched set has asked for its stream. */
    settled: () => jest.advanceTimersByTimeAsync(150),
    /** Past the gate's 2 s gap, so the next run is announced at once. */
    pastTheGap: () => jest.advanceTimersByTimeAsync(2_000),
    watch(pipelineId: string) {
      const told = jest.fn();
      const terminal = jest.fn();
      const offTold = subscribeToPipelineSucceeded(pipelineId, told);
      const offTerminal = subscribeToPipelineTerminal(pipelineId, terminal);
      const leave = () => {
        offTold();
        offTerminal();
      };
      cleanups.push(leave);
      return { told, terminal, leave };
    },
    async accept() {
      harness.server.lastStream().accept();
      await harness.settle();
    },
    /** A run of `pipelineId` finishes: it is recorded, and sent on the newest stream. */
    async run(pipelineId: string, id: string, status: RunStatus = "succeeded") {
      harness.server.record(pipelineId, id, status);
      harness.server.lastStream().push(pipelineId, status, id);
      await harness.settle();
    },
    /** Watches `pipelineId`, lets the set settle and accepts its stream. */
    async open(pipelineId: string) {
      const watched = harness.watch(pipelineId);
      await harness.settled();
      await harness.accept();
      return watched;
    },
    /** The stream ends and the page opens it again, 1 s later. */
    async reconnect() {
      harness.server.lastStream().close();
      await harness.advance(1_000);
      await harness.accept();
    },
  };

  beforeEach(() => {
    jest.useFakeTimers();
    jest.spyOn(Math, "random").mockReturnValue(0);
    harness.server = createRunStreamServer();
    global.fetch = harness.server.fetch as unknown as typeof fetch;
  });

  afterEach(() => {
    cleanups.forEach((leave) => leave());
    cleanups = [];
    resetOutputFreshness();
    resetRunReadBatch();
    global.fetch = realFetch;
    jest.restoreAllMocks();
    jest.useRealTimers();
  });

  return harness;
}

/** A run that finished long before anything watched it. */
export const LONG_AGO = () => Date.now() - 600_000;
