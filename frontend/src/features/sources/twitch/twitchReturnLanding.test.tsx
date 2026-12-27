// HEL-2257: the `/home?twitch=<status>` landing, through the one `useOAuthReturn` hook.

import { waitFor } from "@testing-library/react";

import { renderWithStore } from "../../../test/renderWithStore";
import { useOAuthReturn } from "../googleSheets/useOAuthReturn";
import { saveTwitchValuesRecord, TWITCH_RETURN_KEY } from "./twitchReturnState";

function Landing() {
  useOAuthReturn();
  return null;
}

function land(features: Record<string, boolean>) {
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
    "/home?twitch=connected",
  );
}

beforeEach(() => window.sessionStorage.clear());

const save = () =>
  saveTwitchValuesRecord("user-1", "/sources", "twitch", {
    name: "My channel",
    dataset: "channel_totals",
  });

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

  it("spends the record and opens nothing while the flag is off", async () => {
    save();
    const { store } = land({});
    await waitFor(() => expect(window.sessionStorage.getItem(TWITCH_RETURN_KEY)).toBeNull());
    expect(store.getState().sources.addSourceReopen ?? null).toBeNull();
  });
});
