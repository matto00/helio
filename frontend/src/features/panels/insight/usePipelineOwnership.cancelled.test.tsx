import { configureStore } from "@reduxjs/toolkit";
import { renderHook, waitFor } from "@testing-library/react";
import type { PropsWithChildren } from "react";
import { Provider } from "react-redux";

import { authReducer } from "../../auth/state/authSlice";
import { getPipelineById } from "../../pipelines/services/pipelineService";
import { cancelledError } from "../../../services/runReadErrors";
import { resetPipelineOwnership, usePipelineOwnership } from "./usePipelineOwnership";

// HEL-2276: a cancelled read says nothing about who owns the pipeline, so it is not remembered.

jest.mock("../../pipelines/services/pipelineService", () => ({ getPipelineById: jest.fn() }));

const read = jest.mocked(getPipelineById);

function render() {
  const store = configureStore({ reducer: { auth: authReducer } });
  store.dispatch({
    type: "auth/login/fulfilled",
    payload: { user: { id: "me" }, expiresAt: "2030-01-01T00:00:00Z" },
  });
  const wrapper = ({ children }: PropsWithChildren) => (
    <Provider store={store}>{children}</Provider>
  );
  return renderHook(() => usePipelineOwnership("p1"), { wrapper });
}

afterEach(resetPipelineOwnership);

it("asks again after a cancelled read, and remembers a refused one", async () => {
  read.mockRejectedValueOnce(cancelledError());
  const first = render();
  await waitFor(() => expect(first.result.current).toBe(false));
  first.unmount();

  read.mockResolvedValue({ ownerId: "me" } as never);
  const second = render();
  await waitFor(() => expect(second.result.current).toBe(true));
  expect(read).toHaveBeenCalledTimes(2);

  resetPipelineOwnership();
  read.mockReset();
  read.mockRejectedValue(new Error("403"));
  const third = render();
  await waitFor(() => expect(third.result.current).toBe(false));
  third.unmount();
  render();
  expect(read).toHaveBeenCalledTimes(1);
});
