// HEL-2257: the Twitch source form, its return landing and its feature gate.

import { fireEvent, screen, waitFor } from "@testing-library/react";

import { renderWithStore } from "../../../test/renderWithStore";
import type { ConnectorBrand } from "../../connectors/connectorBrands";
import { createTwitchSource } from "../services/dataSourceService";
import { BRAND_FORMS } from "../ui/brandForms";
import { redirectToTwitch } from "./externalRedirect";
import * as grantService from "./twitchGrantService";
import { TWITCH_RETURN_KEY, takeTwitchReturnRecord, twitchReturnNotice } from "./twitchReturnState";
import { TwitchSourceForm } from "./TwitchSourceForm";

jest.mock("../services/dataSourceService", () => ({
  createTwitchSource: jest.fn(),
  fetchSources: jest.fn().mockResolvedValue([]),
}));
jest.mock("./twitchGrantService", () => ({
  ...jest.requireActual("./twitchGrantService"),
  getTwitchGrantStatus: jest.fn(),
  startTwitchGrant: jest.fn(),
  disconnectTwitchGrant: jest.fn(),
}));
jest.mock("./externalRedirect", () => ({ redirectToTwitch: jest.fn() }));

const createMock = jest.mocked(createTwitchSource);
const grant = jest.mocked(grantService);

const brand: ConnectorBrand = {
  id: "twitch",
  displayName: "Twitch",
  kind: "twitch",
  transport: "http",
  authTypes: ["oauth2"],
  icon: { type: "generic", key: "radio" },
};

function renderForm(
  name = "My channel",
  features: Record<string, boolean> = { twitchSource: true },
) {
  const props = {
    brand,
    name,
    formId: "twitch-test-form",
    onSubmitStart: jest.fn(),
    onNameMissing: jest.fn(),
    onCreated: jest.fn(),
    onClose: jest.fn(),
  };
  renderWithStore(
    <TwitchSourceForm {...props} />,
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
    "/sources",
  );
  return props;
}

const createButton = () => screen.getByRole("button", { name: "Create source" });

beforeEach(() => {
  jest.clearAllMocks();
  window.sessionStorage.clear();
  grant.getTwitchGrantStatus.mockResolvedValue({
    connected: true,
    reconnectNeeded: false,
    login: "streamer_one",
  });
  createMock.mockResolvedValue({ source: { id: "s1", name: "My channel" } } as never);
});

describe("TwitchSourceForm", () => {
  it("is the twitch brand's form, behind the twitchSource feature", () => {
    expect(BRAND_FORMS.twitch?.feature).toBe("twitchSource");
    expect(BRAND_FORMS.twitch?.ownsFooter).toBe(true);
    expect(BRAND_FORMS.twitch?.Form).toBeDefined();
  });

  it("says follower names are other people's and that saved rows stay", async () => {
    grant.getTwitchGrantStatus.mockResolvedValue({ connected: false, reconnectNeeded: false });
    renderForm();
    await screen.findByRole("button", { name: "Connect Twitch" });
    const note = screen.getByTestId("twitch-privacy-note");
    expect(note).toHaveTextContent(/other people/i);
    expect(note).toHaveTextContent(/shared/i);
    expect(note).toHaveTextContent(/stay until/i);
    expect(createButton()).toBeDisabled();
  });

  it("asks to reconnect when the grant needs it", async () => {
    grant.getTwitchGrantStatus.mockResolvedValue({
      connected: false,
      reconnectNeeded: true,
      login: "streamer_one",
    });
    renderForm();
    expect(await screen.findByRole("button", { name: "Reconnect Twitch" })).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "Connect Twitch" })).not.toBeInTheDocument();
    expect(createButton()).toBeDisabled();
  });

  it("saves the chosen dataset before leaving for Twitch", async () => {
    grant.getTwitchGrantStatus.mockResolvedValue({ connected: false, reconnectNeeded: false });
    grant.startTwitchGrant.mockResolvedValue("https://id.twitch.tv/oauth2/authorize?x=1");
    renderForm();
    fireEvent.click(await screen.findByRole("button", { name: "Connect Twitch" }));
    await waitFor(() => expect(redirectToTwitch).toHaveBeenCalled());
    const record = takeTwitchReturnRecord("user-1");
    expect(record?.kind === "values" && record.values).toEqual({
      name: "My channel",
      dataset: "current_stream",
    });
  });

  it("creates with the dataset only", async () => {
    const p = renderForm();
    await screen.findByText(/streamer_one/);
    fireEvent.click(screen.getByRole("combobox", { name: "Data" }));
    fireEvent.click(await screen.findByRole("option", { name: "Recent followers" }));
    fireEvent.click(createButton());
    await waitFor(() => expect(p.onClose).toHaveBeenCalled());
    expect(createMock).toHaveBeenCalledWith("My channel", { dataset: "recent_followers" });
  });

  it("asks for a name before anything is sent", async () => {
    const p = renderForm("");
    await screen.findByText(/streamer_one/);
    fireEvent.click(createButton());
    expect(p.onNameMissing).toHaveBeenCalled();
    expect(createMock).not.toHaveBeenCalled();
  });

  it("keeps a source whose first read failed and does not offer Create again", async () => {
    createMock.mockResolvedValue({
      source: { id: "s1", name: "My channel" },
      fetchError: "Twitch is unavailable right now; try again shortly",
    } as never);
    renderForm();
    await screen.findByText(/streamer_one/);
    fireEvent.click(createButton());
    expect(await screen.findByText(/Twitch is unavailable right now/)).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "Create source" })).not.toBeInTheDocument();
  });

  it("asks Twitch nothing while the flag is off", () => {
    renderForm("x", {});
    expect(grant.getTwitchGrantStatus).not.toHaveBeenCalled();
    expect(screen.queryByRole("button", { name: "Connect Twitch" })).not.toBeInTheDocument();
  });

  it("says beside Disconnect what disconnecting does to existing sources", async () => {
    renderForm();
    await screen.findByRole("button", { name: "Disconnect" });
    expect(
      screen.getByText(
        "Disconnecting removes Helio's access to your Twitch account. Your Twitch sources stay, but they can't be read until you connect Twitch again.",
      ),
    ).toBeInTheDocument();
  });

  it("maps callback codes to notices and ignores another user's saved record", () => {
    expect(twitchReturnNotice("connected", null).tone).toBe("success");
    expect(twitchReturnNotice("access_denied", null).tone).toBe("error");
    window.sessionStorage.setItem(
      TWITCH_RETURN_KEY,
      JSON.stringify({ userId: "other", returnPath: "/sources", savedAt: Date.now() }),
    );
    expect(takeTwitchReturnRecord("user-1")).toBeNull();
  });
});
