// HEL-1643 (design D5/D7): when the run POST's redux result BECOMES terminal while the run-events stream is stale
// or still non-terminal, the stream is closed (sseActive cleared) instead of being held for the rest of the page's
// life. The trigger is a transition, not a level, so a leftover terminal never closes a stream of a NEW run.
import { renderHook } from "@testing-library/react";

import type { RunStatus } from "../types/pipelineStep";
import type { RunEventsState } from "./usePipelineRunEvents";
import { usePipelineRunStream } from "./usePipelineRunStream";

let sse: Partial<RunEventsState> = {};
jest.mock("./usePipelineRunEvents", () => ({ usePipelineRunEvents: () => sse }));

function setup(initial: RunStatus | null) {
  const setSseActive = jest.fn();
  const view = renderHook(
    ({ runStatus, sseActive }: { runStatus: RunStatus | null; sseActive: boolean }) =>
      usePipelineRunStream({
        id: "p1",
        dispatch: jest.fn() as never,
        sseActive,
        setSseActive,
        draftSaveInFlightRef: { current: false },
        refreshRunHistoryAfterRun: jest.fn(),
        runStatus,
      }),
    { initialProps: { runStatus: initial, sseActive: true } },
  );
  return { setSseActive, view };
}

describe("usePipelineRunStream clears sseActive on a redux terminal (HEL-1643)", () => {
  it.each(["succeeded", "failed"] as const)(
    "closes a stale stream when the redux result becomes %s",
    (terminal) => {
      sse = { status: "running", stale: true };
      const { setSseActive, view } = setup("queued");
      expect(setSseActive).not.toHaveBeenCalled();

      view.rerender({ runStatus: terminal, sseActive: true });

      expect(setSseActive).toHaveBeenCalledWith(false);
    },
  );

  it("closes a non-stale stream whose status is still non-terminal (including null)", () => {
    sse = { status: null, stale: false };
    const { setSseActive, view } = setup("queued");
    view.rerender({ runStatus: "succeeded", sseActive: true });
    expect(setSseActive).toHaveBeenCalledWith(false);
  });

  it("leaves a stream alone once its own terminal status has arrived", () => {
    sse = { status: "succeeded", stale: false };
    const { setSseActive, view } = setup("queued");
    view.rerender({ runStatus: "succeeded", sseActive: true });
    expect(setSseActive).not.toHaveBeenCalled();
  });

  it("does not close the stream of a NEW run because the previous run's terminal is still in redux", () => {
    sse = { status: "running", stale: true };
    const { setSseActive, view } = setup("succeeded");
    // A new run activates the stream before redux resets to queued: runStatus is unchanged, so no transition.
    view.rerender({ runStatus: "succeeded", sseActive: false });
    view.rerender({ runStatus: "succeeded", sseActive: true });
    expect(setSseActive).not.toHaveBeenCalled();
  });
});
