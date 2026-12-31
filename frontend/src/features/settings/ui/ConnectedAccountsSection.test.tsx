// HEL-2293: Settings > Connected accounts has one row per provider. The Twitch row's own behaviour is `TwitchAccountSection.test.tsx`.

import { act, fireEvent, screen, waitFor, within } from "@testing-library/react";
import { AxiosError, AxiosHeaders } from "axios";

import { renderWithStore } from "../../../test/renderWithStore";
import * as sheetsService from "../../sources/googleSheets/googleSheetsGrantService";
import * as twitchService from "../../sources/twitch/twitchGrantService";
import { ConnectedAccountsSection } from "./ConnectedAccountsSection";

jest.mock("../../sources/googleSheets/googleSheetsGrantService", () => ({
  ...jest.requireActual("../../sources/googleSheets/googleSheetsGrantService"),
  getGoogleSheetsGrantStatus: jest.fn(),
  disconnectGoogleSheetsGrant: jest.fn(),
}));
jest.mock("../../sources/twitch/twitchGrantService", () => ({
  ...jest.requireActual("../../sources/twitch/twitchGrantService"),
  getTwitchGrantStatus: jest.fn(),
  disconnectTwitchGrant: jest.fn(),
}));

const sheets = jest.mocked(sheetsService);
const twitch = jest.mocked(twitchService);
const twitchNone = { connected: false, reconnectNeeded: false };
const twitchUsable = { connected: true, reconnectNeeded: false, login: "streamer_one" };
const NOTE =
  "If you disconnect, other Helio accounts that use the same Google account lose access to Google Sheets too and must reconnect.";
const EFFECT = `Disconnecting removes Helio's access to your Google Sheets. ${NOTE} Your Google Sheets sources stay, but they can't be read until you connect Google Sheets again. Rows already saved stay until you delete the pipeline or dataset that holds them.`;
const UNCONFIRMED =
  "Helio deleted its copy of the access, but Google did not confirm that it ended. You can remove Helio in your Google Account, among the apps connected to it.";
const OFF =
  "Google Sheets is turned off for your account, so you can't connect again until it is back on.";

function renderSection(features: Record<string, boolean> = { googleSheets: true }) {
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
const rowLabel = (name: string) => screen.queryByText(name, { exact: true });
const loaded = async () => {
  await waitFor(() => expect(sheets.getGoogleSheetsGrantStatus).toHaveBeenCalled());
  await waitFor(() => expect(twitch.getTwitchGrantStatus).toHaveBeenCalled());
  await act(async () => {
    await Promise.allSettled(
      [
        ...sheets.getGoogleSheetsGrantStatus.mock.results,
        ...twitch.getTwitchGrantStatus.mock.results,
      ].map((r) => r.value),
    );
  });
};
const httpError = (status: number) =>
  new AxiosError("off", "ERR", undefined, undefined, {
    status,
    statusText: "",
    data: {},
    headers: {},
    config: { headers: new AxiosHeaders() },
  });

beforeEach(() => {
  jest.clearAllMocks();
  sheets.getGoogleSheetsGrantStatus.mockResolvedValue({ connected: true });
  sheets.disconnectGoogleSheetsGrant.mockResolvedValue(true);
  twitch.getTwitchGrantStatus.mockResolvedValue(twitchNone);
  twitch.disconnectTwitchGrant.mockResolvedValue(undefined);
});

describe("ConnectedAccountsSection", () => {
  it("shows the Google Sheets row alone, with its effect said before the button", async () => {
    renderSection();
    expect(await screen.findByText("Google Sheets is connected.")).toBeInTheDocument();
    expect(screen.getByText(EFFECT)).toBeInTheDocument();
    expect(screen.queryByText(OFF)).not.toBeInTheDocument();
    await loaded();
    expect(rowLabel("Twitch")).not.toBeInTheDocument();
  });

  it("shows the Twitch row alone", async () => {
    sheets.getGoogleSheetsGrantStatus.mockResolvedValue({ connected: false });
    twitch.getTwitchGrantStatus.mockResolvedValue(twitchUsable);
    renderSection();
    expect(await screen.findByText("Connected as streamer_one.")).toBeInTheDocument();
    await loaded();
    expect(rowLabel("Google Sheets")).not.toBeInTheDocument();
  });

  it("shows no section to a user with neither", async () => {
    sheets.getGoogleSheetsGrantStatus.mockResolvedValue({ connected: false });
    renderSection();
    await loaded();
    expect(region()).not.toBeInTheDocument();
  });

  it("disconnects Google Sheets while the flag is off and leaves Twitch", async () => {
    twitch.getTwitchGrantStatus.mockResolvedValue(twitchUsable);
    renderSection({});
    expect(await screen.findByText(OFF)).toBeInTheDocument();
    await screen.findByText("Connected as streamer_one.");
    // Each row's buttons are found by its provider: the labels alone are the same.
    const row = screen.getByRole("group", { name: "Google Sheets" });
    fireEvent.click(within(row).getByRole("button", { name: "Disconnect" }));
    expect(screen.getByText("Disconnect Google Sheets?")).toBeInTheDocument();
    fireEvent.click(screen.getByRole("button", { name: "Confirm disconnect Google Sheets" }));
    const done = await screen.findByText("Google Sheets is disconnected.");
    await waitFor(() => expect(done).toHaveFocus());
    expect(sheets.disconnectGoogleSheetsGrant).toHaveBeenCalledTimes(1);
    expect(twitch.disconnectTwitchGrant).not.toHaveBeenCalled();
    expect(screen.getByText("Connected as streamer_one.")).toBeInTheDocument();
    // A confirmed end at Google adds nothing, and the sentence about other accounts is the Google Sheets row's alone.
    expect(screen.queryByText(UNCONFIRMED, { exact: false })).not.toBeInTheDocument();
    expect(screen.getByRole("group", { name: "Twitch" })).not.toHaveTextContent(NOTE);
  });

  it("says in the focused status that Google did not confirm the end of the access", async () => {
    sheets.disconnectGoogleSheetsGrant.mockResolvedValue(false);
    renderSection();
    await screen.findByText("Google Sheets is connected.");
    fireEvent.click(screen.getByRole("button", { name: "Disconnect" }));
    fireEvent.click(screen.getByRole("button", { name: "Confirm disconnect Google Sheets" }));
    const done = await screen.findByText(UNCONFIRMED, { exact: false });
    expect(done).toHaveTextContent(`Google Sheets is disconnected. ${UNCONFIRMED}`);
    expect(done).toHaveAttribute("role", "status");
    await waitFor(() => expect(done).toHaveFocus());
  });

  it("says a failed disconnect", async () => {
    sheets.disconnectGoogleSheetsGrant.mockRejectedValue(new Error("x"));
    renderSection();
    await screen.findByText("Google Sheets is connected.");
    fireEvent.click(screen.getByRole("button", { name: "Disconnect" }));
    fireEvent.click(screen.getByRole("button", { name: "Confirm disconnect Google Sheets" }));
    expect(
      await screen.findByText("Could not disconnect Google Sheets. Try again."),
    ).toBeInTheDocument();
  });

  it("says a failed status in that provider's row only, with Retry", async () => {
    sheets.getGoogleSheetsGrantStatus.mockRejectedValueOnce(new Error("x"));
    renderSection();
    expect(
      await screen.findByText("Could not check your Google Sheets connection."),
    ).toBeInTheDocument();
    await loaded();
    expect(rowLabel("Twitch")).not.toBeInTheDocument();
    fireEvent.click(screen.getByRole("button", { name: "Retry" }));
    expect(await screen.findByText("Google Sheets is connected.")).toBeInTheDocument();
  });

  it("counts an older backend's 403 as no grant", async () => {
    sheets.getGoogleSheetsGrantStatus.mockRejectedValue(httpError(403));
    renderSection({});
    await loaded();
    expect(region()).not.toBeInTheDocument();
  });
});
