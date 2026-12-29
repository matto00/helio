// HEL-2283: the Twitch row of Settings > Connected accounts. Shown only with a grant or a failed status read; disconnect says its effect first
// and confirms. No Google Sheets grant here, so the section is Twitch's alone.

import { act, fireEvent, screen, waitFor } from "@testing-library/react";
import { AxiosError, AxiosHeaders } from "axios";

import { renderWithStore } from "../../../test/renderWithStore";
import * as grantService from "../../sources/twitch/twitchGrantService";
import { ConnectedAccountsSection } from "./ConnectedAccountsSection";

jest.mock("../../sources/googleSheets/googleSheetsGrantService", () => ({
  ...jest.requireActual("../../sources/googleSheets/googleSheetsGrantService"),
  getGoogleSheetsGrantStatus: jest.fn(() => Promise.resolve({ connected: false })),
}));
jest.mock("../../sources/twitch/twitchGrantService", () => ({
  ...jest.requireActual("../../sources/twitch/twitchGrantService"),
  getTwitchGrantStatus: jest.fn(),
  disconnectTwitchGrant: jest.fn(),
}));

const grant = jest.mocked(grantService);
const connected = { connected: true, reconnectNeeded: false, login: "streamer_one" };
const revoked = { connected: false, reconnectNeeded: true, login: "streamer_one" };
const EFFECT =
  "Disconnecting removes Helio's access to your Twitch account. Your Twitch sources stay, but they can't be read until you connect Twitch again. Rows already saved stay until you delete the pipeline or dataset that holds them.";
const OFF =
  "Twitch is turned off for your account, so you can't connect again until it is back on.";

function renderSection(features: Record<string, boolean> = { twitchSource: true }) {
  return renderWithStore(<ConnectedAccountsSection settledFlags={[]} />, {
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
  });
}

const region = () => screen.queryByRole("region", { name: "Connected accounts" });
const disconnectButton = () => screen.getByRole("button", { name: "Disconnect" });
const confirmButton = () => screen.getByRole("button", { name: "Confirm disconnect Twitch" });
// Waits for the status answer to be applied, so that "nothing is shown" is read after it, not before.
const loaded = async () => {
  await waitFor(() => expect(grant.getTwitchGrantStatus).toHaveBeenCalled());
  await act(async () => {
    await Promise.allSettled(grant.getTwitchGrantStatus.mock.results.map((r) => r.value));
  });
};

beforeEach(() => {
  jest.clearAllMocks();
  grant.getTwitchGrantStatus.mockResolvedValue(connected);
  grant.disconnectTwitchGrant.mockResolvedValue(undefined);
});

describe("TwitchAccountSection", () => {
  it.each([{ twitchSource: true }, {} as Record<string, boolean>])(
    "shows nothing to a user who never connected (%j)",
    async (features) => {
      grant.getTwitchGrantStatus.mockResolvedValue({ connected: false, reconnectNeeded: false });
      renderSection(features);
      expect(region()).not.toBeInTheDocument();
      await loaded();
      expect(region()).not.toBeInTheDocument();
    },
  );

  it("says who is connected and what disconnecting does, with the flag on", async () => {
    renderSection();
    expect(await screen.findByText("Connected as streamer_one.")).toBeInTheDocument();
    expect(screen.getByText(EFFECT)).toBeInTheDocument();
    expect(region()).toHaveTextContent("Accounts on other services that Helio reads for you.");
    expect(screen.queryByText(OFF)).not.toBeInTheDocument();
    expect(screen.queryByRole("button", { name: /connect twitch/i })).not.toBeInTheDocument();
  });

  it("adds that connecting again is not possible while the flag is off", async () => {
    renderSection({});
    expect(await screen.findByText(OFF)).toBeInTheDocument();
    expect(disconnectButton()).toBeEnabled();
  });

  it("says access ended and where to reconnect", async () => {
    grant.getTwitchGrantStatus.mockResolvedValue(revoked);
    renderSection();
    expect(
      await screen.findByText("Access for streamer_one was revoked or expired."),
    ).toBeInTheDocument();
    expect(
      screen.getByText("You can reconnect on the page of a Twitch source, or in Add source."),
    ).toBeInTheDocument();
    expect(disconnectButton()).toBeInTheDocument();
  });

  it("offers no reconnect hint while the flag is off", async () => {
    grant.getTwitchGrantStatus.mockResolvedValue(revoked);
    renderSection({});
    expect(await screen.findByText(OFF)).toBeInTheDocument();
    expect(screen.queryByText(/You can reconnect/)).not.toBeInTheDocument();
  });

  it("confirms, moves focus, and says Twitch is disconnected even if the status read then fails", async () => {
    grant.getTwitchGrantStatus.mockResolvedValueOnce(connected).mockRejectedValue(new Error("x"));
    renderSection({});
    await screen.findByText("Connected as streamer_one.");
    fireEvent.click(disconnectButton());
    expect(screen.getByText("Disconnect Twitch?")).toBeInTheDocument();
    expect(confirmButton()).toHaveFocus();
    fireEvent.click(screen.getByRole("button", { name: "Cancel disconnect Twitch" }));
    expect(disconnectButton()).toHaveFocus();
    expect(grant.disconnectTwitchGrant).not.toHaveBeenCalled();
    fireEvent.click(disconnectButton());
    fireEvent.click(confirmButton(), { detail: 2 });
    expect(grant.disconnectTwitchGrant).not.toHaveBeenCalled();
    fireEvent.click(confirmButton());
    const done = await screen.findByText("Twitch is disconnected.");
    await waitFor(() => expect(done).toHaveFocus());
    expect(grant.disconnectTwitchGrant).toHaveBeenCalledTimes(1);
    expect(screen.queryByText(/Could not check/)).not.toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "Disconnect" })).not.toBeInTheDocument();
  });

  it("says a failed disconnect and keeps the button", async () => {
    grant.disconnectTwitchGrant.mockRejectedValue(new Error("x"));
    renderSection();
    await screen.findByText("Connected as streamer_one.");
    fireEvent.click(disconnectButton());
    fireEvent.click(confirmButton());
    expect(await screen.findByText("Could not disconnect Twitch. Try again.")).toBeInTheDocument();
    await waitFor(() => expect(disconnectButton()).toHaveFocus());
  });

  it("offers Retry when the status could not be read", async () => {
    grant.getTwitchGrantStatus.mockRejectedValueOnce(new Error("x"));
    renderSection();
    expect(await screen.findByText("Could not check your Twitch connection.")).toBeInTheDocument();
    fireEvent.click(screen.getByRole("button", { name: "Retry" }));
    expect(await screen.findByText("Connected as streamer_one.")).toBeInTheDocument();
  });

  it("shows nothing for an older backend's 403", async () => {
    grant.getTwitchGrantStatus.mockRejectedValue(
      new AxiosError("off", "ERR", undefined, undefined, {
        status: 403,
        statusText: "",
        data: {},
        headers: {},
        config: { headers: new AxiosHeaders() },
      }),
    );
    renderSection({});
    await loaded();
    expect(region()).not.toBeInTheDocument();
  });
});
