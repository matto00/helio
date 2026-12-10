import { renderHook, waitFor } from "@testing-library/react";

import { postRefinement, RefinementRequestError } from "../services/refinementService";
import { useRefinement } from "./useRefinement";
import type { RefinementResult } from "../types/refinement";

jest.mock("../services/refinementService", () => ({
  postRefinement: jest.fn(),
  RefinementRequestError: jest.requireActual("../services/refinementService")
    .RefinementRequestError,
}));

const mockedPostRefinement = jest.mocked(postRefinement);

beforeEach(() => {
  jest.resetAllMocks();
});

describe("useRefinement", () => {
  it("starts idle (not loading, no result/error) when active=false", () => {
    const { result } = renderHook(() =>
      useRefinement({ target: { kind: "dashboard", id: "dash-1" }, message: "hi", active: false }),
    );

    expect(result.current).toEqual({
      loading: false,
      result: null,
      error: null,
      errorKind: null,
      errorRetryable: false,
    });
    expect(mockedPostRefinement).not.toHaveBeenCalled();
  });

  it("re-sends the same message when `attempt` changes (HEL-2032 retry)", async () => {
    mockedPostRefinement.mockRejectedValueOnce(new Error("boom"));
    mockedPostRefinement.mockResolvedValueOnce({
      patchSet: { edits: [] },
      conversationId: "conv-1",
    });
    const { result, rerender } = renderHook(
      ({ attempt }) =>
        useRefinement({
          target: { kind: "dashboard", id: "dash-1" },
          message: "hi",
          active: true,
          attempt,
        }),
      { initialProps: { attempt: 0 } },
    );
    await waitFor(() => expect(result.current.error).toBe("Connection failed"));
    expect(result.current.errorRetryable).toBe(true);
    rerender({ attempt: 1 });
    await waitFor(() => expect(result.current.result).not.toBeNull());
    expect(mockedPostRefinement).toHaveBeenCalledTimes(2);
  });

  it("reports a non-retryable failure from the error's own flag", async () => {
    mockedPostRefinement.mockRejectedValueOnce(
      new RefinementRequestError("Chat access is limited.", null, false),
    );
    const { result } = renderHook(() =>
      useRefinement({ target: { kind: "dashboard", id: "dash-1" }, message: "hi", active: true }),
    );
    await waitFor(() => expect(result.current.error).toBe("Chat access is limited."));
    expect(result.current.errorRetryable).toBe(false);
  });

  it("calls postRefinement with {target, message, conversationId} when active=true", async () => {
    const refinementResult: RefinementResult = {
      patchSet: { edits: [] },
      conversationId: "conv-1",
    };
    mockedPostRefinement.mockResolvedValueOnce(refinementResult);

    renderHook(() =>
      useRefinement({
        target: { kind: "dashboard", id: "dash-1" },
        message: "rename the panel",
        active: true,
        conversationId: "conv-0",
      }),
    );

    await waitFor(() => {
      expect(mockedPostRefinement).toHaveBeenCalledWith({
        target: { kind: "dashboard", id: "dash-1" },
        message: "rename the panel",
        conversationId: "conv-0",
      });
    });
  });

  it("sets loading true while the request is in flight, then result on success", async () => {
    const refinementResult: RefinementResult = {
      patchSet: { edits: [] },
      conversationId: "conv-1",
    };
    let resolveRequest: (value: RefinementResult) => void = () => {};
    mockedPostRefinement.mockReturnValueOnce(
      new Promise((resolve) => {
        resolveRequest = resolve;
      }),
    );

    const { result } = renderHook(() =>
      useRefinement({ target: { kind: "dashboard", id: "dash-1" }, message: "hi", active: true }),
    );

    await waitFor(() => expect(result.current.loading).toBe(true));

    resolveRequest(refinementResult);

    await waitFor(() => {
      expect(result.current.loading).toBe(false);
      expect(result.current.result).toEqual(refinementResult);
      expect(result.current.error).toBeNull();
    });
  });

  it("sets error + errorKind on a failed request (RefinementRequestError)", async () => {
    mockedPostRefinement.mockRejectedValueOnce(
      new RefinementRequestError("Model output was invalid twice.", "InvalidProposal"),
    );

    const { result } = renderHook(() =>
      useRefinement({ target: { kind: "dashboard", id: "dash-1" }, message: "hi", active: true }),
    );

    await waitFor(() => {
      expect(result.current.loading).toBe(false);
      expect(result.current.error).toBe("Model output was invalid twice.");
      expect(result.current.errorKind).toBe("InvalidProposal");
      expect(result.current.result).toBeNull();
    });
  });

  it("surfaces a tier-gate refusal's server message as the error (HEL-1205)", async () => {
    mockedPostRefinement.mockRejectedValueOnce(
      new RefinementRequestError("Daily chat message limit reached (50 messages).", null),
    );

    const { result } = renderHook(() =>
      useRefinement({ target: { kind: "dashboard", id: "dash-1" }, message: "hi", active: true }),
    );

    await waitFor(() => {
      expect(result.current.error).toBe("Daily chat message limit reached (50 messages).");
      expect(result.current.errorKind).toBeNull();
    });
  });

  it("sets a generic connection-failure error for a non-RefinementRequestError rejection", async () => {
    mockedPostRefinement.mockRejectedValueOnce(new Error("boom"));

    const { result } = renderHook(() =>
      useRefinement({ target: { kind: "dashboard", id: "dash-1" }, message: "hi", active: true }),
    );

    await waitFor(() => {
      expect(result.current.error).toBe("Connection failed");
      expect(result.current.errorKind).toBeNull();
    });
  });

  it("fires a new request when message changes while active stays true", async () => {
    mockedPostRefinement.mockResolvedValue({ patchSet: { edits: [] }, conversationId: "conv-1" });

    const { rerender } = renderHook(
      ({ message }) =>
        useRefinement({ target: { kind: "dashboard", id: "dash-1" }, message, active: true }),
      { initialProps: { message: "first" } },
    );

    await waitFor(() => expect(mockedPostRefinement).toHaveBeenCalledTimes(1));

    rerender({ message: "second" });

    await waitFor(() => expect(mockedPostRefinement).toHaveBeenCalledTimes(2));
    expect(mockedPostRefinement.mock.calls[1][0]).toMatchObject({ message: "second" });
  });
});
