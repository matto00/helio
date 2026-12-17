import { act, renderHook, waitFor } from "@testing-library/react";

import { httpClient } from "../../../services/httpClient";
import { makeOutput } from "../../../test/remountFixtures";
import { refreshHeldOutputs, resetOutputFreshness } from "../state/outputFreshness";
import { useOutputMeta } from "./useOutputMeta";

// HEL-2043 (skeptic-final-2 CR1): a mounted panel re-reads its Output when an apply or an Undo calls `refreshHeldOutputs`, keeping
// what it shows until the answer arrives, and never otherwise.
jest.mock("../../../services/httpClient", () => ({
  httpClient: { get: jest.fn(), post: jest.fn(), patch: jest.fn(), delete: jest.fn() },
}));
const http = jest.mocked(httpClient);
const withNote = (id: string, annotation: string) => ({
  data: makeOutput(id, "chart", { annotation }),
});
const note = (o: { config?: unknown } | null) =>
  (o?.config as { annotation?: string } | undefined)?.annotation;

beforeEach(() => {
  jest.clearAllMocks();
  resetOutputFreshness();
});

describe("a mounted panel after refreshHeldOutputs", () => {
  it("shows the new config, never goes back to loading, and asks once", async () => {
    http.get.mockResolvedValueOnce(withNote("o1", "Old"));
    const { result } = renderHook(() => useOutputMeta("o1"));
    await waitFor(() => expect(note(result.current.output)).toBe("Old"));
    const seenLoading: boolean[] = [];
    http.get.mockResolvedValueOnce(withNote("o1", "New"));
    act(() => refreshHeldOutputs());
    seenLoading.push(result.current.isLoading);
    await waitFor(() => expect(note(result.current.output)).toBe("New"));
    seenLoading.push(result.current.isLoading);
    expect(seenLoading).toEqual([false, false]);
    expect(http.get).toHaveBeenCalledTimes(2);
  });

  it("makes no request without an apply or an Undo", async () => {
    http.get.mockResolvedValue(withNote("o1", "Old"));
    const { result } = renderHook(() => useOutputMeta("o1"));
    await waitFor(() => expect(result.current.isLoading).toBe(false));
    await act(async () => {
      await Promise.resolve();
    });
    expect(http.get).toHaveBeenCalledTimes(1);
  });

  it("two panels of one Output share one request; a panel with no Output asks for none", async () => {
    http.get.mockResolvedValueOnce(withNote("o1", "Old"));
    const a = renderHook(() => useOutputMeta("o1"));
    const b = renderHook(() => useOutputMeta("o1"));
    const none = renderHook(() => useOutputMeta(null));
    await waitFor(() => expect(note(a.result.current.output)).toBe("Old"));
    await waitFor(() => expect(note(b.result.current.output)).toBe("Old"));
    http.get.mockClear();
    http.get.mockResolvedValue(withNote("o1", "New"));
    act(() => refreshHeldOutputs());
    await waitFor(() => expect(note(a.result.current.output)).toBe("New"));
    await waitFor(() => expect(note(b.result.current.output)).toBe("New"));
    expect(http.get).toHaveBeenCalledTimes(1);
    expect(none.result.current.output).toBeNull();
  });

  it("drops an older answer that lands after a newer one", async () => {
    http.get.mockResolvedValueOnce(withNote("o1", "Old"));
    const { result } = renderHook(() => useOutputMeta("o1"));
    await waitFor(() => expect(note(result.current.output)).toBe("Old"));
    let releaseFirst: (v: unknown) => void = () => undefined;
    http.get.mockReturnValueOnce(new Promise((resolve) => (releaseFirst = resolve)));
    act(() => refreshHeldOutputs());
    http.get.mockResolvedValueOnce(withNote("o1", "Newest"));
    act(() => refreshHeldOutputs());
    await waitFor(() => expect(note(result.current.output)).toBe("Newest"));
    await act(async () => {
      releaseFirst(withNote("o1", "Stale"));
      await Promise.resolve();
    });
    expect(note(result.current.output)).toBe("Newest");
  });

  it("keeps what it shows when the re-read fails, and clears it when the Output is gone", async () => {
    http.get.mockResolvedValueOnce(withNote("o1", "Old"));
    const { result } = renderHook(() => useOutputMeta("o1"));
    await waitFor(() => expect(note(result.current.output)).toBe("Old"));
    http.get.mockRejectedValueOnce(new Error("offline"));
    act(() => refreshHeldOutputs());
    await act(async () => {
      await Promise.resolve();
    });
    expect(note(result.current.output)).toBe("Old");
    const gone = Object.assign(new Error("404"), { isAxiosError: true, response: { status: 404 } });
    http.get.mockRejectedValueOnce(gone);
    act(() => refreshHeldOutputs());
    await waitFor(() => expect(result.current.output).toBeNull());
  });

  it("stops listening when it unmounts", async () => {
    http.get.mockResolvedValue(withNote("o1", "Old"));
    const { result, unmount } = renderHook(() => useOutputMeta("o1"));
    await waitFor(() => expect(result.current.isLoading).toBe(false));
    unmount();
    http.get.mockClear();
    act(() => refreshHeldOutputs());
    expect(http.get).not.toHaveBeenCalled();
  });
});

describe("the first read of a mounted panel (evaluation-8 CR3)", () => {
  it("an old first read that lands after the refresh read does not put the old config back", async () => {
    let releaseFirst: (v: unknown) => void = () => undefined;
    http.get.mockReturnValueOnce(new Promise((resolve) => (releaseFirst = resolve)));
    const { result } = renderHook(() => useOutputMeta("o1"));
    http.get.mockResolvedValueOnce(withNote("o1", "New"));
    act(() => refreshHeldOutputs());
    await waitFor(() => expect(note(result.current.output)).toBe("New"));
    await act(async () => {
      releaseFirst(withNote("o1", "Old"));
      await Promise.resolve();
    });
    expect(note(result.current.output)).toBe("New");
  });

  it("an old first read that FAILS after the refresh read does not clear the panel", async () => {
    let failFirst: (e: unknown) => void = () => undefined;
    http.get.mockReturnValueOnce(new Promise((_, reject) => (failFirst = reject)));
    const { result } = renderHook(() => useOutputMeta("o1"));
    http.get.mockResolvedValueOnce(withNote("o1", "New"));
    act(() => refreshHeldOutputs());
    await waitFor(() => expect(note(result.current.output)).toBe("New"));
    await act(async () => {
      failFirst(new Error("late"));
      await Promise.resolve();
    });
    expect(note(result.current.output)).toBe("New");
  });
});
