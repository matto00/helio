// HEL-2043 (cycle 7): Discard on a draft the saved pipeline moved away from (an assistant apply made it stale) must show the
// saved pipeline, never the old steps with no notice; and a change that lands while a save is in flight is read when the save
// settles. A normal Discard stays a pure client action with no request.

import { act, renderHook } from "@testing-library/react";
import type { ReactNode } from "react";
import { MemoryRouter } from "react-router-dom";

import { getPipelineWithDefinition, saveDraft } from "../services/draftSaveService";
import { pipelineStepsReplaced } from "../state/pipelinesSlice";
import { EMPTY_OVERLAY } from "../state/pipelineDraft";
import { pipelineStepToStep } from "../state/stepNarrowing";
import { threeSteps } from "../ui/pipelineSpineTestKit";
import type { PipelineDraft } from "./usePipelineDraft";
import { usePipelineDraftSave } from "./usePipelineDraftSave";

jest.mock("../services/draftSaveService", () => ({
  ...jest.requireActual("../services/draftSaveService"),
  getPipelineWithDefinition: jest.fn(),
  saveDraft: jest.fn(),
}));

const wrapper = ({ children }: { children: ReactNode }) => <MemoryRouter>{children}</MemoryRouter>;
const INSERTED = {
  ...EMPTY_OVERLAY,
  ops: [
    {
      kind: "insert",
      clientId: "draft-1",
      type: "limit",
      config: { count: 1 },
      anchor: { after: "s1" },
    },
  ],
};
const DRAFTED = { ...EMPTY_OVERLAY, ops: [{ kind: "delete", stepId: "s1" }] };

function summaryOf(changed: boolean) {
  const wire = threeSteps();
  const steps = (
    changed
      ? wire.map((s, i) => (i === 1 ? { ...s, config: { ...s.config, count: 99 } } : s))
      : wire
  ) as typeof wire;
  return {
    wire: steps,
    summary: {
      id: "pipe-1",
      fingerprint: "v1:" + "a".repeat(64),
      roots: [],
      definition: { steps, outputs: [] },
    },
  };
}

/** `stale`: the draft was flagged by `markStale` (the real flag is a ref). `overlay`: what `overlayRef` holds. */
function setup({ stale, overlay = DRAFTED }: { stale: boolean; overlay?: unknown }) {
  const shown = threeSteps().map(pipelineStepToStep);
  const draft = {
    overlayRef: { current: overlay },
    staleRestoredRef: { current: stale },
    staleRestored: false,
    draftSteps: shown,
    draftOutputs: [],
    droppedCount: 0,
    clearDropped: jest.fn(),
    discard: jest.fn(),
    rebase: jest.fn(),
    markStale: jest.fn(),
  } as unknown as PipelineDraft;
  // The real Discard clears the flag at once; the overlay ref follows on the next layout effect, before any network answer.
  jest.mocked(draft.discard).mockImplementation(() => {
    (draft.staleRestoredRef as { current: boolean }).current = false;
  });
  const inFlight = { current: false };
  const dispatch = jest.fn();
  const setSteps = jest.fn();
  const hook = renderHook(
    () =>
      usePipelineDraftSave({
        id: "pipe-1",
        dispatch: dispatch as never,
        pushToast: jest.fn() as never,
        draft,
        stepsRef: { current: shown },
        setSteps,
        roots: [],
        allOutputsRef: { current: [] },
        draftSaveInFlightRef: inFlight,
        setOutputPickRemap: jest.fn(),
        outputsLoaded: false,
        setSseActive: jest.fn(),
        refreshRunHistoryAfterRun: jest.fn(),
        refreshVisibleOutputPreviews: jest.fn(),
        onRunNow: jest.fn(),
        runRole: "owner",
      }),
    { wrapper },
  );
  return { ...hook, draft, dispatch, setSteps, inFlight };
}

/** The page's layout effect clears the overlay ref between Discard and the answer of the read. */
function readAnswers(changed: boolean, afterwards?: () => void) {
  const { summary } = summaryOf(changed);
  jest.mocked(getPipelineWithDefinition).mockImplementation(async () => {
    afterwards?.();
    return summary as never;
  });
  return summary;
}

afterEach(() => jest.resetAllMocks());

describe("Discard on a draft the saved pipeline moved away from", () => {
  it("a normal Discard makes no request", async () => {
    const { result, draft, setSteps } = setup({ stale: false });
    await act(async () => {
      await result.current.discardDraft();
    });
    expect(draft.discard).toHaveBeenCalledTimes(1);
    expect(getPipelineWithDefinition).not.toHaveBeenCalled();
    expect(setSteps).not.toHaveBeenCalled();
    expect(result.current.notice).toBeNull();
  });

  it("adopts the saved definition, even while overlayRef still holds the discarded overlay", async () => {
    const { result, draft, dispatch, setSteps } = setup({ stale: true });
    const summary = readAnswers(true, () => {
      (draft.overlayRef as { current: unknown }).current = EMPTY_OVERLAY;
    });
    await act(async () => {
      await result.current.discardDraft();
    });
    expect(setSteps).toHaveBeenCalledTimes(1);
    expect(dispatch).toHaveBeenCalledWith(
      pipelineStepsReplaced({ pipelineId: "pipe-1", steps: summary.definition.steps as never }),
    );
    expect(draft.markStale).not.toHaveBeenCalled();
    expect(result.current.notice).toBeNull();
  });

  it("shows the stale notice, not the old steps, while the read is out", async () => {
    const { result } = setup({ stale: true });
    let release: (v: unknown) => void = () => undefined;
    jest
      .mocked(getPipelineWithDefinition)
      .mockReturnValue(new Promise((r) => (release = r)) as never);
    let done: Promise<void> = Promise.resolve();
    act(() => {
      done = result.current.discardDraft();
    });
    expect(result.current.notice).toEqual({ kind: "stale" });
    release(summaryOf(false).summary);
    await act(async () => {
      await done;
    });
  });

  it("keeps the stale notice, and shows nothing adopted, when the read fails", async () => {
    const { result, setSteps } = setup({ stale: true });
    jest.mocked(getPipelineWithDefinition).mockRejectedValue(new Error("offline"));
    await act(async () => {
      await result.current.discardDraft();
    });
    expect(setSteps).not.toHaveBeenCalled();
    expect(result.current.notice).toEqual({ kind: "stale" });
  });

  it("keeps a new edit made while the read was out, flagged stale, and adopts nothing under it", async () => {
    const { result, draft, setSteps } = setup({ stale: true });
    readAnswers(true, () => {
      (draft.overlayRef as { current: unknown }).current = DRAFTED;
    });
    await act(async () => {
      await result.current.discardDraft();
    });
    expect(setSteps).not.toHaveBeenCalled();
    expect(draft.markStale).toHaveBeenCalledTimes(1);
    expect(result.current.notice).toEqual({ kind: "stale" });
  });

  it("drops the notice when the saved pipeline turns out to be what the page shows", async () => {
    const { result, draft, setSteps } = setup({ stale: true });
    readAnswers(false, () => {
      (draft.overlayRef as { current: unknown }).current = EMPTY_OVERLAY;
    });
    await act(async () => {
      await result.current.discardDraft();
    });
    expect(setSteps).not.toHaveBeenCalled();
    expect(result.current.notice).toBeNull();
  });
});

describe("an assistant change that lands while a save is in flight", () => {
  it("Discard of a stale draft while a save is out reads nothing yet and keeps the notice up", async () => {
    const { result, inFlight } = setup({ stale: true });
    inFlight.current = true;
    await act(async () => {
      await result.current.discardDraft();
    });
    expect(getPipelineWithDefinition).not.toHaveBeenCalled();
    expect(result.current.notice).toEqual({ kind: "stale" });
  });

  it("is read when the save settles, even when the save was refused", async () => {
    const { result, draft, inFlight } = setup({ stale: false });
    let releaseSaveRead: (v: unknown) => void = () => undefined;
    // First read: the save's own, held. The save was made against a base the server has since moved away from, so it is refused.
    jest
      .mocked(getPipelineWithDefinition)
      .mockImplementationOnce(() => new Promise((r) => (releaseSaveRead = r)) as never)
      .mockResolvedValue(summaryOf(true).summary as never);
    let saving: Promise<void> = Promise.resolve();
    act(() => {
      saving = result.current.saveAndRun();
    });
    expect(inFlight.current).toBe(true);
    // The assistant's apply lands now: nothing is read while the save is out.
    await act(async () => {
      await result.current.syncWithSaved();
    });
    expect(getPipelineWithDefinition).toHaveBeenCalledTimes(1);
    expect(draft.markStale).not.toHaveBeenCalled();
    releaseSaveRead(summaryOf(true).summary);
    await act(async () => {
      await saving;
    });
    expect(inFlight.current).toBe(false);
    expect(getPipelineWithDefinition).toHaveBeenCalledTimes(2);
    expect(draft.markStale).toHaveBeenCalledTimes(1);
  });

  it("is read when the save SUCCEEDS, and the page ends on the applied step", async () => {
    const { result, draft, dispatch, inFlight } = setup({ stale: false, overlay: INSERTED });
    // The save succeeded: its Save & run cleared the overlay, as the real `discard` does.
    jest.mocked(draft.discard).mockImplementation(() => {
      (draft.overlayRef as { current: unknown }).current = EMPTY_OVERLAY;
    });
    const same = summaryOf(false).summary;
    (same as { fingerprint: string }).fingerprint = "v1:" + "a".repeat(64);
    const applied = summaryOf(true);
    jest
      .mocked(getPipelineWithDefinition)
      .mockResolvedValueOnce(same as never)
      .mockResolvedValue(applied.summary as never);
    let release: (v: unknown) => void = () => undefined;
    jest.mocked(saveDraft).mockReturnValue(new Promise((r) => (release = r)) as never);
    let saving: Promise<void> = Promise.resolve();
    act(() => {
      saving = result.current.saveAndRun();
    });
    await act(async () => {
      await Promise.resolve();
    });
    expect(inFlight.current).toBe(true);
    // The assistant's apply lands while the save is out: nothing is read yet.
    await act(async () => {
      await result.current.syncWithSaved();
    });
    expect(getPipelineWithDefinition).toHaveBeenCalledTimes(1);
    release({
      saved: { applicationId: "app-1", definition: { steps: same.definition.steps, outputs: [] } },
      run: { started: false },
    });
    await act(async () => {
      await saving;
    });
    expect(draft.discard).toHaveBeenCalledTimes(1);
    expect(getPipelineWithDefinition).toHaveBeenCalledTimes(2);
    expect(draft.markStale).not.toHaveBeenCalled();
    expect(dispatch).toHaveBeenCalledWith(
      pipelineStepsReplaced({ pipelineId: "pipe-1", steps: applied.wire as never }),
    );
  });

  it("is not read at all when nothing was missed", async () => {
    const { result, inFlight } = setup({ stale: false });
    jest.mocked(getPipelineWithDefinition).mockResolvedValue(summaryOf(true).summary as never);
    await act(async () => {
      await result.current.saveAndRun();
    });
    expect(inFlight.current).toBe(false);
    expect(getPipelineWithDefinition).toHaveBeenCalledTimes(1);
  });
});
