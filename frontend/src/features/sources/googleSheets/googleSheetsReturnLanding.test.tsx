// HEL-2293: the `/home?googleSheets=<status>` landing of a sign-in started on a source's own page.

import { screen, waitFor } from "@testing-library/react";
import { useLocation } from "react-router-dom";

import { renderWithStore } from "../../../test/renderWithStore";
import { sheetsOnUser } from "../../../test/sheetsOn";
import { RETURN_KEY } from "./googleSheetsReturnState";
import { useOAuthReturn } from "./useOAuthReturn";

const SOURCE_ID = "3f2b8c1a-9d4e-4a7b-8c6f-1e2d3a4b5c6d";

function Landing() {
  useOAuthReturn();
  const location = useLocation();
  return <p data-testid="at">{`${location.pathname}${location.search}`}</p>;
}

beforeEach(() => window.sessionStorage.clear());

describe("the Google Sheets return landing from a source's page", () => {
  it.each([
    ["connected", "Google Sheets connected. Preview Budget to check it."],
    ["access_denied", "Google Sheets was not connected: access was declined."],
  ])("goes back to the source's page after %s and says so", async (status, message) => {
    window.sessionStorage.setItem(
      RETURN_KEY,
      JSON.stringify({
        userId: "user-1",
        sourcePage: { id: SOURCE_ID, name: "Budget" },
        savedAt: Date.now(),
      }),
    );
    const { store } = renderWithStore(
      <Landing />,
      { auth: { status: "authenticated", currentUser: sheetsOnUser() } },
      `/home?googleSheets=${status}`,
    );
    await waitFor(() =>
      expect(screen.getByTestId("at")).toHaveTextContent(`/sources/${SOURCE_ID}`),
    );
    expect(store.getState().toasts.items.map((t: { message: string }) => t.message)).toEqual([
      message,
    ]);
    expect(store.getState().sources.addSourceReopen ?? null).toBeNull();
    expect(window.sessionStorage.getItem(RETURN_KEY)).toBeNull();
  });
});
