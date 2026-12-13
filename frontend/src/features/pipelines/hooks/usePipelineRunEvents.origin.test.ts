import { renderHook, waitFor } from "@testing-library/react";
import { usePipelineRunEvents } from "./usePipelineRunEvents";

// HEL-2117: the editor hook's run-events fetch must target the API origin, not the SPA host.
jest.mock("../../../config/env", () => ({ API_BASE_URL: "https://api.example.test" }));

describe("usePipelineRunEvents targets the API origin (HEL-2117)", () => {
  const realFetch = global.fetch;
  afterEach(() => {
    global.fetch = realFetch;
  });

  it("fetches run-events from API_BASE_URL", async () => {
    const fetchMock = jest.fn().mockResolvedValue({
      ok: true,
      status: 200,
      headers: { get: () => "text/event-stream" },
      body: new ReadableStream<Uint8Array>({ start: () => undefined }),
    } as unknown as Response);
    global.fetch = fetchMock as unknown as typeof fetch;

    const { unmount } = renderHook(() =>
      usePipelineRunEvents({ pipelineId: "pipe-hook-origin", active: true }),
    );
    await waitFor(() => expect(fetchMock).toHaveBeenCalled());
    expect(fetchMock.mock.calls[0][0]).toBe(
      "https://api.example.test/api/pipelines/pipe-hook-origin/run-events",
    );
    unmount();
  });
});
