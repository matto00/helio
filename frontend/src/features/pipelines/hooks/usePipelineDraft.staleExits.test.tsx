// HEL-2043 (cycle 7): the ways out of the state "the saved pipeline moved away from this draft" (`markStale`), on the real draft
// hook. Each exit must leave the flag and the overlay consistent; the page-level reads are in usePipelineDraftSave.discardStale.

import { act, renderHook } from "@testing-library/react";

import { EMPTY_OVERLAY } from "../state/pipelineDraft";
import { pipelineStepToStep } from "../state/stepNarrowing";
import type { Step } from "../types/step";
import { threeSteps } from "../ui/pipelineSpineTestKit";
import { usePipelineDraft } from "./usePipelineDraft";

const base = (): Step[] => threeSteps().map(pipelineStepToStep);

function mount(steps: Step[]) {
  return renderHook(
    ({ s }: { s: Step[] }) =>
      usePipelineDraft({
        baseSteps: s,
        baseStepsRef: { current: s },
        baseOutputs: [],
        outputsStatus: "loaded",
        pipelineId: "pipe-1",
        ready: true,
        editable: true,
      }),
    { initialProps: { s: steps } },
  );
}

beforeEach(() => window.sessionStorage.clear());

describe("exits from a draft flagged stale", () => {
  it("Discard clears the flag and the overlay together", () => {
    const { result } = mount(base());
    act(() => result.current.deleteStep("s1"));
    act(() => result.current.markStale());
    expect(result.current.staleRestored).toBe(true);
    expect(result.current.hasDraft).toBe(true);
    act(() => result.current.discard());
    expect(result.current.staleRestored).toBe(false);
    expect(result.current.staleRestoredRef.current).toBe(false);
    expect(result.current.hasDraft).toBe(false);
    expect(result.current.overlay).toBe(EMPTY_OVERLAY);
  });

  it("Reload (rebase) over the new saved steps clears the flag and keeps the edits that still apply", () => {
    const { result } = mount(base());
    act(() => result.current.deleteStep("s1"));
    act(() => result.current.markStale());
    let dropped = -1;
    act(() => {
      dropped = result.current.rebase(base(), [], null);
    });
    expect(dropped).toBe(0);
    expect(result.current.staleRestored).toBe(false);
    expect(result.current.hasDraft).toBe(true);
  });

  it("Reload drops, and counts, an edit whose step the assistant deleted", () => {
    const { result } = mount(base());
    act(() => result.current.deleteStep("s1"));
    act(() => result.current.markStale());
    let dropped = -1;
    act(() => {
      dropped = result.current.rebase(
        base().filter((s) => s.id !== "s1"),
        [],
        null,
      );
    });
    expect(dropped).toBe(1);
    expect(result.current.hasDraft).toBe(false);
    expect(result.current.staleRestored).toBe(false);
  });

  it("a second markStale (a second assistant apply) changes nothing", () => {
    const { result } = mount(base());
    act(() => result.current.deleteStep("s1"));
    act(() => result.current.markStale());
    act(() => result.current.markStale());
    expect(result.current.staleRestored).toBe(true);
    expect(result.current.overlay.ops).toHaveLength(1);
  });
});
