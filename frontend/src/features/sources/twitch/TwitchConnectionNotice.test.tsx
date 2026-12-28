// HEL-2283: what a Twitch source's page says about the grant, for every row of the design's table, and the status re-read after a failed
// preview or refresh (through the real SourceDetailPanel).

import { act, fireEvent, screen, waitFor } from "@testing-library/react";

import { renderWithStore } from "../../../test/renderWithStore";
import { fetchRestPreview, refreshSource } from "../services/dataSourceService";
import type { DataSource } from "../types/dataSource";
import { SourceDetailPanel } from "../ui/SourceDetailPanel";
import { redirectToTwitch } from "./externalRedirect";
import * as grantService from "./twitchGrantService";
import { takeTwitchReturnRecord } from "./twitchReturnState";

jest.mock("../services/dataSourceService", () => ({
  fetchRestPreview: jest.fn(),
  fetchCsvPreview: jest.fn(),
  refreshSource: jest.fn(),
  fetchSources: jest.fn().mockResolvedValue([]),
  fetchSourceReferences: jest.fn(() => Promise.resolve([])),
  deleteSource: jest.fn(),
  updateSource: jest.fn(),
}));
jest.mock("./twitchGrantService", () => ({
  ...jest.requireActual("./twitchGrantService"),
  getTwitchGrantStatus: jest.fn(),
  startTwitchGrant: jest.fn(),
  disconnectTwitchGrant: jest.fn(),
}));
jest.mock("./externalRedirect", () => ({ redirectToTwitch: jest.fn() }));

const grant = jest.mocked(grantService);
const ID = "3f2b8c1a-9d4e-4a7b-8c6f-1e2d3a4b5c6d";

const source = (withSchema = true) =>
  ({
    id: ID,
    name: "My stream",
    type: "twitch",
    createdAt: "2026-12-01T00:00:00Z",
    updatedAt: "2026-12-01T00:00:00Z",
    inferredSchema: withSchema ? [{ name: "title", dataType: "string", nullable: true }] : [],
    config: { dataset: "current_stream", broadcasterId: "1001", channel: "streamer_one" },
  }) as DataSource;

const usable = { connected: true, reconnectNeeded: false, login: "streamer_one" };
const mine = { ...usable, broadcasterId: "1001" };
const revoked = { ...mine, connected: false, reconnectNeeded: true };
const none = { connected: false, reconnectNeeded: false };
const other = { ...usable, login: "streamer_two", broadcasterId: "2002" };

const REVOKED_TEXT =
  "Twitch access for streamer_one was revoked or expired, so this source can't be read. Reconnect Twitch to read it again.";
const OFF_TEXT =
  "Twitch is turned off for your account, so this source can't be read. The source and its saved data are kept.";

function renderPage(features: Record<string, boolean> = { twitchSource: true }, withSchema = true) {
  return renderWithStore(
    <SourceDetailPanel source={source(withSchema)} />,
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
    `/sources/${ID}`,
  );
}

const button = (name: string) => screen.queryByRole("button", { name });
const noGrantButtons = () => {
  expect(button("Connect Twitch")).not.toBeInTheDocument();
  expect(button("Reconnect Twitch")).not.toBeInTheDocument();
  expect(button("Disconnect")).not.toBeInTheDocument();
};
// Waits for the status answer to be applied, so that "nothing is shown" is read after it, not before.
const settled = async () => {
  await waitFor(() => expect(grant.getTwitchGrantStatus).toHaveBeenCalled());
  await act(async () => {
    await Promise.allSettled(grant.getTwitchGrantStatus.mock.results.map((r) => r.value));
  });
};

beforeEach(() => {
  jest.clearAllMocks();
  window.sessionStorage.clear();
  grant.getTwitchGrantStatus.mockResolvedValue(mine);
});

describe("the Twitch source page's connection notice", () => {
  it("says nothing while the grant is usable for this source, even after a rename", async () => {
    grant.getTwitchGrantStatus.mockResolvedValue({ ...mine, login: "renamed_one" });
    renderPage();
    await settled();
    noGrantButtons();
    expect(screen.queryByText(/can't be read|turned off|Checking/)).not.toBeInTheDocument();
  });

  it("claims no wrong account from an answer without a broadcaster id", async () => {
    grant.getTwitchGrantStatus.mockResolvedValue({ ...usable, login: "streamer_two" });
    renderPage();
    await settled();
    noGrantButtons();
  });

  it("offers Reconnect for a revoked grant and saves the way back", async () => {
    grant.getTwitchGrantStatus.mockResolvedValue(revoked);
    grant.startTwitchGrant.mockResolvedValue("https://id.twitch.tv/oauth2/authorize?x=1");
    renderPage();
    expect(await screen.findByText(REVOKED_TEXT)).toBeInTheDocument();
    fireEvent.click(screen.getByRole("button", { name: "Reconnect Twitch" }));
    await waitFor(() => expect(redirectToTwitch).toHaveBeenCalled());
    expect(takeTwitchReturnRecord("user-1")).toMatchObject({
      returnPath: `/sources/${ID}`,
      sourcePage: { id: ID, name: "My stream" },
    });
  });

  it("offers Connect, naming the channel, without a grant", async () => {
    grant.getTwitchGrantStatus.mockResolvedValue(none);
    renderPage();
    expect(
      await screen.findByText(
        "Twitch is not connected, so this source can't be read. Connect Twitch as streamer_one to read it again.",
      ),
    ).toBeInTheDocument();
    expect(button("Connect Twitch")).toBeInTheDocument();
  });

  it("names both channels when another account is connected", async () => {
    grant.getTwitchGrantStatus.mockResolvedValue(other);
    renderPage();
    expect(
      await screen.findByText(
        "This source reads the Twitch channel streamer_one, but streamer_two is connected. Reconnect Twitch as streamer_one to read it. Helio keeps one Twitch account, so sources that read streamer_two then stop working.",
      ),
    ).toBeInTheDocument();
    expect(button("Reconnect Twitch")).toBeInTheDocument();
  });

  it("asks for this source's channel when another account's grant needs a reconnect", async () => {
    grant.getTwitchGrantStatus.mockResolvedValue({
      ...other,
      connected: false,
      reconnectNeeded: true,
    });
    renderPage();
    expect(
      await screen.findByText(
        "Twitch access was revoked or expired, so this source can't be read. Reconnect Twitch as streamer_one to read it again.",
      ),
    ).toBeInTheDocument();
    expect(button("Reconnect Twitch")).toBeInTheDocument();
  });

  it("offers Retry when the status could not be read", async () => {
    grant.getTwitchGrantStatus.mockRejectedValueOnce(new Error("down")).mockResolvedValue(revoked);
    renderPage();
    expect(await screen.findByText("Could not check your Twitch connection.")).toBeInTheDocument();
    fireEvent.click(screen.getByRole("button", { name: "Retry" }));
    expect(await screen.findByText(REVOKED_TEXT)).toBeInTheDocument();
  });

  it("says Twitch is not available yet when start answers 503", async () => {
    grant.getTwitchGrantStatus.mockResolvedValue(none);
    grant.startTwitchGrant.mockRejectedValue(new grantService.TwitchGrantStartError("unavailable"));
    renderPage();
    fireEvent.click(await screen.findByRole("button", { name: "Connect Twitch" }));
    expect(await screen.findByText("Twitch is not available yet.")).toBeInTheDocument();
    noGrantButtons();
  });

  it.each([
    ["no grant", none],
    ["a usable grant", mine],
    ["a revoked grant", revoked],
  ])("offers no Connect or Reconnect while off, with %s", async (name, status) => {
    grant.getTwitchGrantStatus.mockResolvedValue(status);
    renderPage({});
    expect(await screen.findByText(OFF_TEXT, { exact: false })).toBeInTheDocument();
    await settled();
    noGrantButtons();
    if (status === none) {
      expect(screen.queryByRole("link")).not.toBeInTheDocument();
    } else {
      const first =
        name === "a revoked grant"
          ? "Helio still has your Twitch account streamer_one on record."
          : "Your Twitch account streamer_one is still connected.";
      const link = await screen.findByRole("link", { name: "Settings" });
      expect(link.closest("p")?.textContent).toBe(`${first} You can disconnect it in Settings.`);
      expect(link).toHaveAttribute("href", "/settings#connected-accounts");
    }
  });

  it("shows only the off text while off when the status fails", async () => {
    grant.getTwitchGrantStatus.mockRejectedValue(new Error("down"));
    renderPage({});
    await settled();
    expect(screen.getByText(OFF_TEXT)).toBeInTheDocument();
    expect(screen.queryByText(/Could not check/)).not.toBeInTheDocument();
  });

  it("reads the status again after a failed preview, so Reconnect appears", async () => {
    grant.getTwitchGrantStatus.mockResolvedValueOnce(mine).mockResolvedValue(revoked);
    jest.mocked(fetchRestPreview).mockRejectedValue(new Error("revoked"));
    renderPage();
    await settled();
    noGrantButtons();
    fireEvent.click(screen.getByRole("button", { name: "Preview" }));
    expect(await screen.findByRole("button", { name: "Reconnect Twitch" })).toBeInTheDocument();
  });

  it("reads the status again after a failed refresh", async () => {
    grant.getTwitchGrantStatus.mockResolvedValueOnce(mine).mockResolvedValue(revoked);
    jest.mocked(refreshSource).mockRejectedValue(new Error("revoked"));
    renderPage({ twitchSource: true }, false);
    await settled();
    fireEvent.click(screen.getByRole("button", { name: "Refresh source" }));
    expect(await screen.findByRole("button", { name: "Reconnect Twitch" })).toBeInTheDocument();
  });
});
