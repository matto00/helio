// HEL-2286: an ended session keeps its behaviour. Real store, real HTTP client and its 401 interceptor; only the
// transport is replaced.
import { act, render } from "@testing-library/react";
import { AxiosError, type AxiosAdapter } from "axios";
import { Provider } from "react-redux";

import { httpClient, setupAuthInterceptor } from "../../../services/httpClient";
import { store } from "../../../store/store";
import { DatasetRowGrid } from "./DatasetRowGrid";

const navigate = jest.fn();

const unauthorized: AxiosAdapter = (config) => {
  const response = { status: 401, data: {}, statusText: "", headers: {}, config };
  return Promise.reject(new AxiosError("401", "ERR_BAD_REQUEST", config, {}, response));
};

beforeAll(() => {
  setupAuthInterceptor(store.dispatch, navigate);
  httpClient.defaults.adapter = unauthorized;
});

describe("DatasetRowGrid: a 401 on its requests", () => {
  it("guard: ends the session as before and leaves nothing of the failure in the slice", async () => {
    render(
      <Provider store={store}>
        <DatasetRowGrid sourceId="src-401" />
      </Provider>,
    );
    await act(async () => new Promise((resolve) => setTimeout(resolve, 0)));

    expect(navigate).toHaveBeenCalledWith("/login");
    expect(store.getState().datasetRows.bySource["src-401"]).toBeUndefined();
  });
});
