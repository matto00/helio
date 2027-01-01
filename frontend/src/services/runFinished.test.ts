import { renderHook, waitFor } from "@testing-library/react";

import { usePipelineRunEvents } from "../features/pipelines/hooks/usePipelineRunEvents";
import { onRunFinished } from "./runFinished";

// HEL-517: the pipeline page's own run stream also tells the alert inbox that a run ended.
describe("runFinished, fed by the pipeline page's stream", () => {
  const realFetch = global.fetch;
  afterEach(() => {
    global.fetch = realFetch;
  });

  it("reports one end for one run, and nothing while it is still running", async () => {
    let send: (text: string) => void = () => undefined;
    const body = new ReadableStream<Uint8Array>({
      start: (controller) => {
        send = (text) => controller.enqueue(new TextEncoder().encode(text));
      },
    });
    global.fetch = jest.fn().mockResolvedValue({
      ok: true,
      status: 200,
      headers: { get: () => "text/event-stream" },
      body,
    }) as unknown as typeof fetch;
    const ended = jest.fn();
    const off = onRunFinished(ended);
    const { result, unmount } = renderHook(() =>
      usePipelineRunEvents({ pipelineId: "p-ended", active: true }),
    );
    await waitFor(() => expect(global.fetch).toHaveBeenCalled());

    send('event: run-status\ndata: {"status":"running","runId":"r1"}\n\n');
    await waitFor(() => expect(result.current.status).toBe("running"));
    expect(ended).not.toHaveBeenCalled();

    send('event: run-status\ndata: {"status":"succeeded","runId":"r1"}\n\n');
    await waitFor(() => expect(result.current.status).toBe("succeeded"));
    expect(ended).toHaveBeenCalledTimes(1);
    off();
    unmount();
  });
});
