// HEL-2043 (evaluation-5, change request 1): the assistant opens over a live pipeline page, so an apply or an Undo can change
// the saved steps under it. The page then reads the saved definition: with no draft it adopts it, with a draft it keeps the
// draft and shows the existing "changed since you started editing" notice, and when the definition is what the page already
// shows (its own save, an edit that changed nothing) it does nothing at all.

import { act, renderHook } from "@testing-library/react";
import type { ReactNode } from "react";
import { MemoryRouter } from "react-router-dom";

import { getPipelineWithDefinition } from "../services/draftSaveService";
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

function setup({ hasDraft, saved }: { hasDraft: boolean; saved: "same" | "changed" }) {
  const wire = threeSteps();
  const shown = wire.map(pipelineStepToStep);
  const next = (
    saved === "same"
      ? wire
      : wire.map((s, i) => (i === 1 ? { ...s, config: { ...s.config, count: 99 } } : s))
  ) as typeof wire;
  jest.mocked(getPipelineWithDefinition).mockResolvedValue({
    id: "pipe-1",
    fingerprint: "v1:" + "a".repeat(64),
    roots: [],
    definition: { steps: next, outputs: [] },
  } as never);
  const draft = {
    overlayRef: {
      current: hasDraft
        ? { ...EMPTY_OVERLAY, ops: [{ kind: "delete", stepId: "s1" }] }
        : EMPTY_OVERLAY,
    },
    staleRestoredRef: { current: false },
    staleRestored: false,
    draftSteps: shown,
    droppedCount: 0,
    clearDropped: jest.fn(),
    discard: jest.fn(),
    rebase: jest.fn(),
    markStale: jest.fn(),
  } as unknown as PipelineDraft;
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
        draftSaveInFlightRef: { current: false },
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
  return { ...hook, draft, dispatch, setSteps, next };
}

afterEach(() => jest.clearAllMocks());

describe("the saved pipeline changed outside the open page", () => {
  it("adopts the saved definition when there is no draft", async () => {
    const { result, dispatch, setSteps, draft, next } = setup({
      hasDraft: false,
      saved: "changed",
    });
    await act(async () => {
      await result.current.syncWithSaved();
    });
    expect(setSteps).toHaveBeenCalledTimes(1);
    expect(dispatch).toHaveBeenCalledWith(
      pipelineStepsReplaced({ pipelineId: "pipe-1", steps: next }),
    );
    expect(draft.markStale).not.toHaveBeenCalled();
    expect(result.current.notice).toBeNull();
  });

  it("keeps the draft and flags it stale when a draft is open", async () => {
    const { result, setSteps, draft } = setup({ hasDraft: true, saved: "changed" });
    await act(async () => {
      await result.current.syncWithSaved();
    });
    expect(draft.markStale).toHaveBeenCalledTimes(1);
    expect(setSteps).not.toHaveBeenCalled();
  });

  it("does nothing when the saved definition is what the page already shows", async () => {
    const { result, dispatch, setSteps, draft } = setup({ hasDraft: false, saved: "same" });
    await act(async () => {
      await result.current.syncWithSaved();
    });
    expect(setSteps).not.toHaveBeenCalled();
    expect(dispatch).not.toHaveBeenCalled();
    expect(draft.markStale).not.toHaveBeenCalled();
    expect(result.current.notice).toBeNull();
  });
});
