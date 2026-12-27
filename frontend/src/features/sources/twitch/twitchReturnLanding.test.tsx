// HEL-2257: the `/home?twitch=<status>` landing, through the one `useOAuthReturn` hook.

import { screen, waitFor } from "@testing-library/react";
import { useLocation } from "react-router-dom";

import { renderWithStore } from "../../../test/renderWithStore";
import { useOAuthReturn } from "../googleSheets/useOAuthReturn";
import { saveTwitchValuesRecord, TWITCH_RETURN_KEY } from "./twitchReturnState";

const SOURCE_ID = "3f2b8c1a-9d4e-4a7b-8c6f-1e2d3a4b5c6d";

function Landing() {
  useOAuthReturn();
  const location = useLocation();
  return <p data-testid="at">{`${location.pathname}${location.search}`}</p>;
}

function land(features: Record<string, boolean>, status = "connected") {
  return renderWithStore(
    <Landing />,
    {
      auth: {
        status: "authenticated",
        currentUser: {
          id: "user-1",
          email: "a@example.com",
          displayName: null,
          avatarUrl: null,
          createdAt: "2026-01-01T00:00:00Z",
          tier: "owner",
          features,
        },
      },
    },
    `/home?twitch=${status}`,
  );
}

beforeEach(() => window.sessionStorage.clear());

const save = () =>
  saveTwitchValuesRecord("user-1", "/sources", "twitch", {
    name: "My channel",
    dataset: "channel_totals",
  });

const saveSourcePage = () =>
  window.sessionStorage.setItem(
    TWITCH_RETURN_KEY,
    JSON.stringify({
      userId: "user-1",
      sourcePage: { id: SOURCE_ID, name: "My stream" },
      savedAt: Date.now(),
    }),
  );

describe("the Twitch return landing", () => {
  it("reopens Add source with the saved values and spends the record", async () => {
    save();
    const { store } = land({ twitchSource: true });
    await waitFor(() =>
      expect(store.getState().sources.addSourceReopen).toMatchObject({
        brandId: "twitch",
        returnPath: "/sources",
        values: { name: "My channel", dataset: "channel_totals" },
      }),
    );
    expect(window.sessionStorage.getItem(TWITCH_RETURN_KEY)).toBeNull();
  });

  it.each([
    ["connected", "Twitch connected. Preview My stream to check it."],
    ["access_denied", "Twitch was not connected: access was declined."],
  ])("goes back to the source's page after %s and says so", async (status, message) => {
    saveSourcePage();
    const { store } = land({ twitchSource: true }, status);
    await waitFor(() =>
      expect(screen.getByTestId("at")).toHaveTextContent(`/sources/${SOURCE_ID}`),
    );
    expect(store.getState().toasts.items.map((t: { message: string }) => t.message)).toEqual([
      message,
    ]);
    expect(store.getState().sources.addSourceReopen ?? null).toBeNull();
  });

  it("spends the record and opens nothing while the flag is off", async () => {
    save();
    const { store } = land({});
    await waitFor(() => expect(window.sessionStorage.getItem(TWITCH_RETURN_KEY)).toBeNull());
    expect(store.getState().sources.addSourceReopen ?? null).toBeNull();
  });
});
