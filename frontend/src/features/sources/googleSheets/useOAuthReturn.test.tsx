// HEL-514 D6: `useOAuthReturn` consumes the `/home?googleSheets=<status>` landing once per load, with the signed-in user known.

import { configureStore } from "@reduxjs/toolkit";
import { act, render, screen, waitFor } from "@testing-library/react";
import { StrictMode } from "react";
import { Provider } from "react-redux";
import { MemoryRouter, useLocation } from "react-router-dom";

import { SHEETS_ON } from "../../../test/sheetsOn";
import { authReducer, setAuth } from "../../auth/state/authSlice";
import { sourcesReducer } from "../state/sourcesSlice";
import { toastsReducer } from "../../toasts/state/toastsSlice";
import {
  RETURN_KEY,
  saveCreatedSourceRecord,
  saveValuesRecord,
  type SheetsFormValues,
} from "./googleSheetsReturnState";
import { useOAuthReturn } from "./useOAuthReturn";

const values: SheetsFormValues = {
  name: "Budget",
  connectorId: "c1",
  spreadsheet: "abc",
  tab: "Sheet1",
  range: "A1:D20",
};
const user = (id: string) => ({
  id,
  email: `${id}@example.com`,
  displayName: null,
  avatarUrl: null,
  createdAt: "2026-01-01T00:00:00Z",
  tier: "free" as const,
  // HEL-2216 set-up: the client ignores the return from Google while the Sheets flag is off, so these specs state a user it is on for.
  features: { ...SHEETS_ON },
});

function Harness() {
  useOAuthReturn();
  const location = useLocation();
  return <div data-testid="at">{`${location.pathname}${location.search}`}</div>;
}

function mount(initial: string, userId: string | null) {
  const store = configureStore({
    reducer: { auth: authReducer, sources: sourcesReducer, toasts: toastsReducer },
    preloadedState: {
      auth: {
        currentUser: userId ? user(userId) : null,
        status: userId ? ("authenticated" as const) : ("loading" as const),
        submitStatus: "idle" as const,
        mfaChallenge: null,
      },
    },
  });
  render(
    <StrictMode>
      <Provider store={store}>
        <MemoryRouter initialEntries={[initial]}>
          <Harness />
        </MemoryRouter>
      </Provider>
    </StrictMode>,
  );
  return store;
}
const at = () => screen.getByTestId("at").textContent;
const toasts = (store: ReturnType<typeof mount>) =>
  store.getState().toasts.items.map((t: { message: string }) => t.message);

beforeEach(() => window.sessionStorage.clear());

describe("useOAuthReturn", () => {
  it("removes the googleSheets parameter (keeping the others), goes to the saved route and sets the reopen, once under StrictMode", async () => {
    saveValuesRecord("u1", "/sources?tab=2", "google_sheets", values);
    const store = mount("/home?x=1&googleSheets=connected", "u1");
    await waitFor(() => expect(at()).toBe("/sources?tab=2"));
    expect(store.getState().sources.addSourceReopen).toMatchObject({
      brandId: "google_sheets",
      values,
      returnPath: "/sources?tab=2",
      nested: false,
    });
    expect(window.sessionStorage.getItem(RETURN_KEY)).toBeNull();
    // StrictMode double-runs the effect: the second run must not take the "nothing saved" path.
    expect(toasts(store)).toHaveLength(1);
    expect(toasts(store)[0]).toMatch(/connected/i);
  });

  it("with nothing saved, strips the parameter, stays on the same page and shows a short notice", async () => {
    const store = mount("/home?googleSheets=connected", "u1");
    await waitFor(() => expect(at()).toBe("/home"));
    expect(store.getState().sources.addSourceReopen).toBeNull();
    expect(toasts(store)).toEqual([expect.stringMatching(/Add source/)]);
  });

  it("a created-source record goes back to the route, shows the refresh notice and opens no form", async () => {
    saveCreatedSourceRecord("u1", "/sources", { id: "s1", name: "Budget" });
    const store = mount("/home?googleSheets=connected", "u1");
    await waitFor(() => expect(at()).toBe("/sources"));
    expect(store.getState().sources.addSourceReopen).toBeNull();
    expect(toasts(store)).toEqual(["Google Sheets connected. Refresh Budget to read it."]);
  });

  it("a failed status with a created-source record shows that status's message, not the connected one", async () => {
    saveCreatedSourceRecord("u1", "/sources", { id: "s1", name: "Budget" });
    const store = mount("/home?googleSheets=access_denied", "u1");
    await waitFor(() => expect(at()).toBe("/sources"));
    expect(toasts(store)).toHaveLength(1);
    expect(toasts(store)[0]).toMatch(/declined/);
    expect(toasts(store)[0]).not.toMatch(/connected\./);
  });

  it("a failed status with saved values still reopens the form, with the curated message", async () => {
    saveValuesRecord("u1", "/sources", "google_sheets", values);
    const store = mount("/home?googleSheets=scope_not_granted", "u1");
    await waitFor(() => expect(at()).toBe("/sources"));
    expect(store.getState().sources.addSourceReopen?.values).toEqual(values);
    expect(toasts(store)[0]).toMatch(/read-only access/);
  });

  it("keeps the nested flag in the reopen", async () => {
    saveValuesRecord("u1", "/pipelines", "google_sheets", values, Date.now(), true);
    const store = mount("/home?googleSheets=connected", "u1");
    await waitFor(() => expect(at()).toBe("/pipelines"));
    expect(store.getState().sources.addSourceReopen?.nested).toBe(true);
  });

  it("an older-than-15-minutes record is ignored", async () => {
    saveValuesRecord("u1", "/sources", "google_sheets", values, Date.now() - 16 * 60 * 1000);
    const store = mount("/home?googleSheets=connected", "u1");
    await waitFor(() => expect(at()).toBe("/home"));
    expect(store.getState().sources.addSourceReopen).toBeNull();
  });

  it("another user's record is not shown and is deleted", async () => {
    saveValuesRecord("someone-else", "/sources", "google_sheets", values);
    const store = mount("/home?googleSheets=connected", "u1");
    await waitFor(() => expect(at()).toBe("/home"));
    expect(store.getState().sources.addSourceReopen).toBeNull();
    expect(window.sessionStorage.getItem(RETURN_KEY)).toBeNull();
  });

  it("while the user is not known (auth loading) it keeps the record and the URL, then consumes once the user is known", async () => {
    saveValuesRecord("u1", "/sources", "google_sheets", values);
    const store = mount("/home?googleSheets=connected", null);
    expect(at()).toBe("/home?googleSheets=connected");
    expect(window.sessionStorage.getItem(RETURN_KEY)).not.toBeNull();
    expect(store.getState().sources.addSourceReopen).toBeNull();
    act(() => {
      store.dispatch(setAuth({ user: user("u1") }));
    });
    await waitFor(() => expect(at()).toBe("/sources"));
    expect(store.getState().sources.addSourceReopen?.values).toEqual(values);
  });

  it("does nothing without a googleSheets parameter", async () => {
    saveValuesRecord("u1", "/sources", "google_sheets", values);
    const store = mount("/home", "u1");
    expect(at()).toBe("/home");
    expect(window.sessionStorage.getItem(RETURN_KEY)).not.toBeNull();
    expect(toasts(store)).toEqual([]);
  });
});
