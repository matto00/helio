import { configureStore } from "@reduxjs/toolkit";
import { render, waitFor } from "@testing-library/react";
import { Provider } from "react-redux";

import { PHONE_SHELL_QUERY } from "../../app/shell/useIsPhoneShell";
import { pipelinesReducer } from "../../features/pipelines/state/pipelinesSlice";
import type { PickerId } from "./sections";
import { usePickerCollectionLoad } from "./usePickerCollectionLoad";

// HEL-2078 (covers HEL-2095): on a cold deep link to /pipelines/:id at phone width nothing else loads the pipelines list,
// so the sheet showed "Build your first pipeline". The hook requests the current picker's collection while it is idle,
// at phone width only, and never again once it is loading or loaded.

const mockGetPipelines = jest.fn();
jest.mock("../../features/pipelines/services/pipelineService", () => ({
  ...jest.requireActual("../../features/pipelines/services/pipelineService"),
  getPipelines: (...args: unknown[]) => mockGetPipelines(...args),
}));

function setPhone(phone: boolean) {
  window.matchMedia = jest.fn().mockImplementation((query: string) => ({
    matches: phone && query === PHONE_SHELL_QUERY,
    media: query,
    addEventListener: jest.fn(),
    removeEventListener: jest.fn(),
  })) as unknown as typeof window.matchMedia;
}

function makeStore(status: "idle" | "loading" | "succeeded" | "failed") {
  const base = pipelinesReducer(undefined, { type: "@@init" });
  return configureStore({
    reducer: { pipelines: pipelinesReducer },
    preloadedState: { pipelines: { ...base, status } },
  });
}

function Probe({ pickerId }: { pickerId: PickerId }) {
  usePickerCollectionLoad(pickerId);
  return null;
}

function mount(status: "idle" | "loading" | "succeeded" | "failed", pickerId: PickerId) {
  return render(
    <Provider store={makeStore(status)}>
      <Probe pickerId={pickerId} />
    </Provider>,
  );
}

describe("usePickerCollectionLoad", () => {
  beforeEach(() => {
    mockGetPipelines.mockReset().mockResolvedValue([]);
  });

  it("requests the pipelines list once when the collection is idle on the pipelines picker at phone width", async () => {
    setPhone(true);
    mount("idle", "pipelines");
    await waitFor(() => expect(mockGetPipelines).toHaveBeenCalledTimes(1));
  });

  it.each(["loading", "succeeded", "failed"] as const)(
    "does not request a collection that is %s",
    async (status) => {
      setPhone(true);
      mount(status, "pipelines");
      await new Promise((resolve) => setTimeout(resolve, 0));
      expect(mockGetPipelines).not.toHaveBeenCalled();
    },
  );

  it.each(["dashboards", "sources", "chat", "other"] as const)(
    "requests no pipelines for the %s picker",
    async (pickerId) => {
      setPhone(true);
      mount("idle", pickerId);
      await new Promise((resolve) => setTimeout(resolve, 0));
      expect(mockGetPipelines).not.toHaveBeenCalled();
    },
  );

  it("requests nothing at desktop width, where the side list loads its own collection", async () => {
    setPhone(false);
    mount("idle", "pipelines");
    await new Promise((resolve) => setTimeout(resolve, 0));
    expect(mockGetPipelines).not.toHaveBeenCalled();
  });
});
