// HEL-514 evaluation-5: what the Sheets form does with a restored connector id while the connector list loads or fails to load.

import { act, fireEvent, screen, waitFor } from "@testing-library/react";

import { fetchConnectors } from "../../connectors/services/connectorEntityService";
import { redirectToGoogle } from "./externalRedirect";
import { RETURN_KEY } from "./googleSheetsReturnState";
import {
  URL_INPUT,
  createButton,
  createMock,
  grant,
  renderForm,
  setUpSheetsFormMocks,
  sheetsConnector,
  sheetsForm,
} from "./googleSheetsFormTestSupport";

jest.mock("../../connectors/services/connectorEntityService", () =>
  require("../test/AddSourceModalMockFactories").connectorEntityServiceMock(),
);
jest.mock("../services/dataSourceService", () =>
  require("../test/AddSourceModalMockFactories").dataSourceServiceMock(),
);
jest.mock("./googleSheetsGrantService", () => {
  const actual = jest.requireActual<typeof import("./googleSheetsGrantService")>(
    "./googleSheetsGrantService",
  );
  return {
    GoogleSheetsGrantStartError: actual.GoogleSheetsGrantStartError,
    getGoogleSheetsGrantStatus: jest.fn(),
    startGoogleSheetsGrant: jest.fn(),
    disconnectGoogleSheetsGrant: jest.fn(),
  };
});
jest.mock("./externalRedirect", () => ({ redirectToGoogle: jest.fn() }));

beforeEach(setUpSheetsFormMocks);

const INITIAL = { connectorId: "conn-1", spreadsheet: URL_INPUT, tab: "Sheet1", range: "A1:D20" };
const fetchMock = jest.mocked(fetchConnectors);
const savedValues = () =>
  JSON.parse(window.sessionStorage.getItem(RETURN_KEY) as string).values as {
    connectorId: string | null;
  };

async function pressConnect() {
  fireEvent.click(await screen.findByRole("button", { name: "Connect Google Sheets" }));
  await waitFor(() => expect(redirectToGoogle).toHaveBeenCalled());
}

describe("Connect saves the chosen connector id", () => {
  beforeEach(() => {
    grant.getGoogleSheetsGrantStatus.mockResolvedValue({ connected: false });
    grant.startGoogleSheetsGrant.mockResolvedValue("https://accounts.google.com/c");
  });

  it("while the list is still loading, it saves the restored id, not null", async () => {
    fetchMock.mockReturnValue(new Promise<never>(() => {}));
    renderForm({ initial: INITIAL });
    await pressConnect();
    expect(savedValues().connectorId).toBe("conn-1");
  });

  it("when the list failed to load, it still saves the restored id (it is not known to be gone)", async () => {
    fetchMock.mockRejectedValue(new Error("down"));
    renderForm({ initial: INITIAL });
    await screen.findByRole("button", { name: "Retry" });
    await pressConnect();
    expect(savedValues().connectorId).toBe("conn-1");
  });

  it("when the list loaded and the id is gone, it saves null (no phantom selection)", async () => {
    fetchMock.mockResolvedValue([]);
    renderForm({ initial: INITIAL });
    await waitFor(() =>
      expect(screen.getByText(/No Acme Sheets Connector exists yet/)).toBeTruthy(),
    );
    await pressConnect();
    expect(savedValues().connectorId).toBeNull();
  });
});

describe("a failed connector list", () => {
  it("shows the failure in the picker with Retry, not 'No ... Connector exists yet'", async () => {
    fetchMock.mockRejectedValue(new Error("down"));
    renderForm({ initial: INITIAL });
    const alert = await screen.findByRole("alert");
    expect(alert).toHaveTextContent("Your connectors could not be loaded.");
    expect(screen.getByRole("button", { name: "Retry" })).toBeEnabled();
    expect(screen.queryByText(/Connector exists yet/)).toBeNull();
    expect(screen.queryByText(/No Acme Sheets Connector yet/)).toBeNull();
  });

  it("Retry fetches the list again; the restored connector resolves, Create works and focus lands on the picker", async () => {
    fetchMock.mockRejectedValueOnce(new Error("down")).mockResolvedValue([sheetsConnector]);
    renderForm({ initial: INITIAL });
    await screen.findByText("Google Sheets is connected.");
    const retry = await screen.findByRole("button", { name: "Retry" });
    retry.focus();
    fireEvent.click(retry);
    await waitFor(() =>
      expect(screen.getByRole("combobox", { name: "Connector" })).toHaveTextContent(
        "Acme sheet connector",
      ),
    );
    expect(fetchMock).toHaveBeenCalledTimes(2);
    expect(screen.queryByRole("button", { name: "Retry" })).toBeNull();
    expect(screen.getByRole("combobox", { name: "Connector" })).toHaveFocus();
    await waitFor(() => expect(createButton()).toBeEnabled());
    fireEvent.submit(sheetsForm());
    await waitFor(() => expect(createMock).toHaveBeenCalledTimes(1));
  });

  it("Retry failing again keeps the failure, re-enables Retry and keeps focus on it", async () => {
    fetchMock.mockRejectedValue(new Error("down"));
    renderForm({ initial: INITIAL });
    const retry = await screen.findByRole("button", { name: "Retry" });
    retry.focus();
    fireEvent.click(retry);
    await waitFor(() => expect(fetchMock).toHaveBeenCalledTimes(2));
    await waitFor(() => expect(screen.getByRole("button", { name: "Retry" })).toBeEnabled());
    expect(screen.getByRole("alert")).toHaveTextContent("Your connectors could not be loaded.");
    expect(screen.getByRole("button", { name: "Retry" })).toHaveFocus();
  });

  it("Retry in flight: the button is disabled, a second press does not fetch again, and Create stays disabled", async () => {
    fetchMock.mockRejectedValueOnce(new Error("down"));
    renderForm({ initial: INITIAL });
    const retry = await screen.findByRole("button", { name: "Retry" });
    let resolveList: (v: never) => void = () => {};
    fetchMock.mockReturnValue(new Promise<never>((r) => (resolveList = r as (v: never) => void)));
    fireEvent.click(retry);
    const retrying = await screen.findByRole("button", { name: "Retrying…" });
    expect(retrying).toBeDisabled();
    fireEvent.click(retrying);
    expect(fetchMock).toHaveBeenCalledTimes(2);
    expect(createButton()).toBeDisabled();
    fireEvent.submit(sheetsForm());
    expect(createMock).not.toHaveBeenCalled();
    await act(async () => resolveList([sheetsConnector] as never));
    await waitFor(() => expect(createButton()).toBeEnabled());
  });

  it("Create does not ask for a reload; it points at Retry", async () => {
    fetchMock.mockRejectedValue(new Error("down"));
    renderForm({ initial: INITIAL });
    await screen.findByRole("button", { name: "Retry" });
    await waitFor(() => expect(createButton()).toBeEnabled());
    fireEvent.submit(sheetsForm());
    const message = await screen.findByText(/Your connectors could not be loaded\. Use Retry/);
    expect(message.textContent).not.toMatch(/reload/i);
    expect(createMock).not.toHaveBeenCalled();
  });
});

// evaluation-6 change request 1: the connector message is derived, shown only while no connector is resolved.
describe("the connector message follows the connector, not the last submit", () => {
  it("goes when a Retry resolves the restored connector", async () => {
    fetchMock.mockRejectedValueOnce(new Error("down")).mockResolvedValue([sheetsConnector]);
    renderForm({ initial: INITIAL });
    await screen.findByRole("button", { name: "Retry" });
    await waitFor(() => expect(createButton()).toBeEnabled());
    fireEvent.submit(sheetsForm());
    await screen.findByText(/Use Retry in the Connector field/);
    fireEvent.click(screen.getByRole("button", { name: "Retry" }));
    await waitFor(() =>
      expect(screen.getByRole("combobox", { name: "Connector" })).toHaveTextContent(
        "Acme sheet connector",
      ),
    );
    expect(screen.queryByText(/Use Retry in the Connector field/)).toBeNull();
    expect(screen.queryByText("A Connector is required.")).toBeNull();
  });

  it("goes when the user picks a connector after 'A Connector is required.'", async () => {
    renderForm();
    await screen.findByText("Google Sheets is connected.");
    fireEvent.change(screen.getByLabelText("Spreadsheet"), { target: { value: URL_INPUT } });
    fireEvent.change(screen.getByLabelText("Tab"), { target: { value: "Sheet1" } });
    fireEvent.change(screen.getByLabelText("Range"), { target: { value: "A1:D20" } });
    fireEvent.submit(sheetsForm());
    await screen.findByText("A Connector is required.");
    fireEvent.click(screen.getByRole("combobox", { name: "Connector" }));
    fireEvent.click(await screen.findByRole("option", { name: /Acme sheet connector/ }));
    expect(screen.queryByText("A Connector is required.")).toBeNull();
  });

  it("after a Retry that finds the restored id gone, says a connector is required (not 'use Retry')", async () => {
    fetchMock.mockRejectedValueOnce(new Error("down")).mockResolvedValue([]);
    renderForm({ initial: INITIAL });
    await screen.findByRole("button", { name: "Retry" });
    await waitFor(() => expect(createButton()).toBeEnabled());
    fireEvent.submit(sheetsForm());
    await screen.findByText(/Use Retry in the Connector field/);
    fireEvent.click(screen.getByRole("button", { name: "Retry" }));
    expect(await screen.findByText("A Connector is required.")).toBeInTheDocument();
    expect(screen.queryByText(/Use Retry in the Connector field/)).toBeNull();
  });
});

// evaluation-6 change request 2: Retry puts focus back only when it was lost, never over a field the user has moved to.
describe("focus after Retry", () => {
  async function retryInFlight() {
    fetchMock.mockRejectedValueOnce(new Error("down"));
    renderForm({ initial: INITIAL });
    const retry = await screen.findByRole("button", { name: "Retry" });
    let settle: (ok: boolean) => void = () => {};
    fetchMock.mockReturnValue(
      new Promise<never>((resolve, reject) => {
        settle = (ok) => (ok ? resolve([sheetsConnector] as never) : reject(new Error("down")));
      }),
    );
    retry.focus();
    fireEvent.click(retry);
    await screen.findByRole("button", { name: "Retrying…" });
    const tab = screen.getByLabelText("Tab");
    tab.focus();
    return { tab, settle };
  }

  it("keeps focus on the field the user moved to when the retry succeeds", async () => {
    const { tab, settle } = await retryInFlight();
    await act(async () => settle(true));
    await waitFor(() => expect(screen.queryByRole("button", { name: "Retrying…" })).toBeNull());
    expect(tab).toHaveFocus();
  });

  it("keeps focus on the field the user moved to when the retry fails again", async () => {
    const { tab, settle } = await retryInFlight();
    await act(async () => settle(false));
    await waitFor(() => expect(screen.getByRole("button", { name: "Retry" })).toBeEnabled());
    expect(tab).toHaveFocus();
  });
});

describe("focus after a Retry that leaves no picker", () => {
  it("lands on the field's own create button when the loaded list is empty (focus must not fall to the page)", async () => {
    fetchMock.mockRejectedValueOnce(new Error("down")).mockResolvedValue([]);
    renderForm({ initial: INITIAL });
    const retry = await screen.findByRole("button", { name: "Retry" });
    retry.focus();
    fireEvent.click(retry);
    const create = await screen.findByRole("button", { name: "+ Create new Connector" });
    await waitFor(() => expect(create).toHaveFocus());
  });
});
