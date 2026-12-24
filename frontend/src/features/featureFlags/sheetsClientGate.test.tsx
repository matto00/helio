// HEL-2216 D7: the client check. The server already leaves the Sheets brand out of the list for a user the flag is off for; on top of that the
// app checks `useFeature("googleSheets")` before it shows the Sheets tile and form, the grant panel, or acts on the return from Google.
// Every case here has the Sheets brand IN the brand list (or a saved return) and the flag OFF or MISSING on the user.

import { configureStore } from "@reduxjs/toolkit";
import { render, screen, waitFor } from "@testing-library/react";
import { StrictMode } from "react";
import { Provider } from "react-redux";
import { MemoryRouter, useLocation } from "react-router-dom";

import brandsOn from "../../../../shared-test-fixtures/connector-brands/brands.json";
import { renderWithStore } from "../../test/renderWithStore";
import { sheetsOnUser } from "../../test/sheetsOn";
import { authReducer } from "../auth/state/authSlice";
import type { User } from "../auth/types/user";
import type { ConnectorBrand } from "../connectors/connectorBrands";
import { saveValuesRecord } from "../sources/googleSheets/googleSheetsReturnState";
import { useOAuthReturn } from "../sources/googleSheets/useOAuthReturn";
import { listConnectorBrands } from "../sources/services/connectorService";
import { sourcesReducer } from "../sources/state/sourcesSlice";
import { AddSourceModal } from "../sources/ui/AddSourceModal";
import { toastsReducer } from "../toasts/state/toastsSlice";
import {
  renderForm,
  setUpSheetsFormMocks,
} from "../sources/googleSheets/googleSheetsFormTestSupport";

jest.mock("../connectors/services/connectorEntityService", () =>
  require("../sources/test/AddSourceModalMockFactories").connectorEntityServiceMock(),
);
jest.mock("../sources/services/connectorService", () =>
  require("../sources/test/AddSourceModalMockFactories").connectorServiceMock(),
);
jest.mock("../sources/services/dataSourceService", () =>
  require("../sources/test/AddSourceModalMockFactories").dataSourceServiceMock(),
);
jest.mock("../sources/googleSheets/googleSheetsGrantService", () => ({
  ...jest.requireActual("../sources/googleSheets/googleSheetsGrantService"),
  getGoogleSheetsGrantStatus: jest.fn(() => Promise.resolve({ connected: false })),
}));

const withFeatures = (features?: Record<string, boolean>): User => {
  const user = sheetsOnUser();
  if (features === undefined) delete user.features;
  else user.features = features;
  return user;
};

const LOADED_MARKER: ConnectorBrand = {
  id: "loaded_marker",
  displayName: "Loaded marker",
  kind: "csv",
  transport: "file",
  authTypes: ["none"],
  icon: { type: "generic", key: "file" },
};

beforeEach(() => {
  HTMLDialogElement.prototype.showModal = jest.fn(function (this: HTMLDialogElement) {
    this.setAttribute("open", "");
  });
  HTMLDialogElement.prototype.close = jest.fn(function (this: HTMLDialogElement) {
    this.removeAttribute("open");
  });
  jest.mocked(listConnectorBrands).mockResolvedValue(brandsOn as ConnectorBrand[]);
});

describe("the Add source picker", () => {
  it.each([
    ["false", { googleSheets: false }],
    ["missing", {}],
    ["no features object", undefined],
  ])(
    "shows no Google Sheets tile when the brand list carries it but the flag is %s for the user",
    async (_label, features) => {
      // HEL-2252: a brand only the server's list carries and no flag hides, so its tile proves that list was applied.
      jest
        .mocked(listConnectorBrands)
        .mockResolvedValue([...(brandsOn as ConnectorBrand[]), LOADED_MARKER]);
      renderWithStore(<AddSourceModal onClose={jest.fn()} />, {
        auth: { status: "authenticated", currentUser: withFeatures(features) },
      });
      await screen.findByRole("radio", { name: "Loaded marker" });
      expect(screen.queryByRole("radio", { name: "Google Sheets" })).not.toBeInTheDocument();
    },
  );

  it("shows the tile when the flag is on for the user (the control)", async () => {
    renderWithStore(<AddSourceModal onClose={jest.fn()} />, {
      auth: { status: "authenticated", currentUser: withFeatures({ googleSheets: true }) },
    });
    expect(await screen.findByRole("radio", { name: "Google Sheets" })).toBeInTheDocument();
  });
});

describe("the Sheets form's grant panel", () => {
  beforeEach(setUpSheetsFormMocks);

  it("is not rendered when the flag is off for the user", async () => {
    renderForm({}, { googleSheets: false });
    expect(document.querySelector(".google-sheets-grant")).toBeNull();
  });

  it("is rendered when the flag is on (the control)", async () => {
    renderForm();
    await waitFor(() => expect(document.querySelector(".google-sheets-grant")).not.toBeNull());
  });
});

describe("the return from Google (/home?googleSheets=<status>)", () => {
  const values = {
    name: "Budget",
    connectorId: "c1",
    spreadsheet: "abc",
    tab: "Sheet1",
    range: "A1:D20",
  };

  function Harness() {
    useOAuthReturn();
    const location = useLocation();
    return <div data-testid="at">{`${location.pathname}${location.search}`}</div>;
  }

  function mount(user: User) {
    const store = configureStore({
      reducer: { auth: authReducer, sources: sourcesReducer, toasts: toastsReducer },
      preloadedState: {
        auth: {
          currentUser: user,
          status: "authenticated" as const,
          submitStatus: "idle" as const,
          mfaChallenge: null,
        },
      },
    });
    render(
      <StrictMode>
        <Provider store={store}>
          <MemoryRouter initialEntries={["/home?x=1&googleSheets=connected"]}>
            <Harness />
          </MemoryRouter>
        </Provider>
      </StrictMode>,
    );
    return store;
  }

  beforeEach(() => window.sessionStorage.clear());

  it("with the flag off, ignores a stale landing: clears the parameter, says nothing, sets no reopen", async () => {
    saveValuesRecord("user-1", "/sources?tab=2", "google_sheets", values);
    const store = mount(withFeatures({ googleSheets: false }));
    await waitFor(() => expect(screen.getByTestId("at").textContent).toBe("/home?x=1"));
    expect(store.getState().toasts.items).toHaveLength(0);
    expect(store.getState().sources.addSourceReopen ?? null).toBeNull();
  });

  it("with the flag on, handles the landing as before (the control)", async () => {
    saveValuesRecord("user-1", "/sources?tab=2", "google_sheets", values);
    const store = mount(withFeatures({ googleSheets: true }));
    await waitFor(() => expect(screen.getByTestId("at").textContent).toBe("/sources?tab=2"));
    expect(store.getState().sources.addSourceReopen).not.toBeNull();
  });
});
