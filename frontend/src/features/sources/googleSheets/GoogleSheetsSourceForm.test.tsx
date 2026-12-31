// HEL-514 D5/D6: the Google Sheets source form: fields, the `parameters` create body, no preview step, the read-failure-after-create
// state, grant state from the status route only, and what Connect/Reconnect save before leaving for Google.

import { act, fireEvent, screen, waitFor } from "@testing-library/react";

import { redirectToGoogle } from "./externalRedirect";
import * as grantService from "./googleSheetsGrantService";
import { RETURN_KEY } from "./googleSheetsReturnState";

jest.mock("../../connectors/services/connectorEntityService", () =>
  require("../test/AddSourceModalMockFactories").connectorEntityServiceMock(),
);
jest.mock("../services/dataSourceService", () =>
  require("../test/AddSourceModalMockFactories").dataSourceServiceMock(),
);
jest.mock("./googleSheetsGrantService", () => {
  const actual = jest.requireActual<typeof grantService>("./googleSheetsGrantService");
  return {
    GoogleSheetsGrantStartError: actual.GoogleSheetsGrantStartError,
    getGoogleSheetsGrantStatus: jest.fn(),
    startGoogleSheetsGrant: jest.fn(),
    disconnectGoogleSheetsGrant: jest.fn(),
  };
});
jest.mock("./externalRedirect", () => ({ redirectToGoogle: jest.fn() }));

import {
  SOURCE,
  URL_INPUT,
  createButton,
  createMock,
  fill,
  grant,
  renderForm,
  setUpSheetsFormMocks,
} from "./googleSheetsFormTestSupport";

beforeEach(setUpSheetsFormMocks);

describe("GoogleSheetsSourceForm create", () => {
  it("shows spreadsheet, tab, range, the connector picker and its own Create; no preview button", async () => {
    renderForm();
    expect(screen.getByLabelText("Spreadsheet")).toBeInTheDocument();
    expect(screen.getByLabelText("Tab")).toBeInTheDocument();
    expect(screen.getByLabelText("Range")).toBeInTheDocument();
    expect(screen.getByRole("combobox", { name: "Connector" })).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: /preview/i })).toBeNull();
    expect(await screen.findByText("Google Sheets is connected.")).toBeInTheDocument();
  });

  it("creates through createRestSource with the connector and a parameters body, taking the id out of a URL", async () => {
    const { onCreated, onClose } = renderForm();
    await screen.findByText("Google Sheets is connected.");
    await fill();
    fireEvent.click(createButton());
    await waitFor(() => expect(createMock).toHaveBeenCalledTimes(1));
    expect(createMock).toHaveBeenCalledWith("Budget", {
      connectorId: "conn-1",
      parameters: { spreadsheetId: "abc_123-X", tab: "Sheet1", range: "A1:D20" },
    });
    await waitFor(() => expect(onCreated).toHaveBeenCalledWith("src-1"));
    expect(onClose).toHaveBeenCalled();
  });

  it("refuses an input that is neither an id nor a Sheets link, without a request", async () => {
    renderForm();
    await screen.findByText("Google Sheets is connected.");
    await fill("not a sheet!");
    fireEvent.click(createButton());
    expect(await screen.findByText(/spreadsheet ID or a Google Sheets link/i)).toBeInTheDocument();
    expect(createMock).not.toHaveBeenCalled();
  });

  it("asks the modal to flag a missing name and sends nothing", async () => {
    const { onNameMissing } = renderForm({ name: "  " });
    await screen.findByText("Google Sheets is connected.");
    await fill();
    fireEvent.click(createButton());
    expect(onNameMissing).toHaveBeenCalledWith("Name is required.");
    expect(createMock).not.toHaveBeenCalled();
  });

  it("restores the values saved before the round trip, once, at mount", async () => {
    renderForm({
      initial: { connectorId: "conn-1", spreadsheet: "abc", tab: "Data", range: "B2:C9" },
    });
    expect((screen.getByLabelText("Spreadsheet") as HTMLInputElement).value).toBe("abc");
    expect((screen.getByLabelText("Tab") as HTMLInputElement).value).toBe("Data");
    expect((screen.getByLabelText("Range") as HTMLInputElement).value).toBe("B2:C9");
    // The restored connector id resolves once the connector list has loaded.
    await waitFor(() =>
      expect(screen.getByRole("combobox", { name: "Connector" })).toHaveTextContent(
        "Acme sheet connector",
      ),
    );
    await screen.findByText("Google Sheets is connected.");
    expect(createButton()).toBeEnabled();
  });
});

describe("GoogleSheetsSourceForm grant state", () => {
  it("with no grant: Create is disabled and Connect is offered, from the status route", async () => {
    grant.getGoogleSheetsGrantStatus.mockResolvedValue({ connected: false });
    renderForm();
    await fill();
    expect(await screen.findByRole("button", { name: "Connect Google Sheets" })).toBeEnabled();
    expect(createButton()).toBeDisabled();
  });

  it("Connect saves the form values, then leaves for Google", async () => {
    grant.getGoogleSheetsGrantStatus.mockResolvedValue({ connected: false });
    grant.startGoogleSheetsGrant.mockResolvedValue("https://accounts.google.com/c");
    renderForm();
    await fill();
    fireEvent.click(await screen.findByRole("button", { name: "Connect Google Sheets" }));
    await waitFor(() =>
      expect(redirectToGoogle).toHaveBeenCalledWith("https://accounts.google.com/c"),
    );
    const saved = JSON.parse(window.sessionStorage.getItem(RETURN_KEY) as string);
    expect(saved).toMatchObject({
      userId: "user-1",
      returnPath: "/sources?tab=1",
      brandId: "acme_sheets",
      values: {
        name: "Budget",
        connectorId: "conn-1",
        spreadsheet: URL_INPUT,
        tab: "Sheet1",
        range: "A1:D20",
      },
    });
    expect(saved).not.toHaveProperty("createdSource");
  });

  it("a 503 start shows the curated not-available state, saves nothing and does not leave", async () => {
    grant.getGoogleSheetsGrantStatus.mockResolvedValue({ connected: false });
    grant.startGoogleSheetsGrant.mockRejectedValue(
      new grantService.GoogleSheetsGrantStartError("unavailable"),
    );
    renderForm();
    fireEvent.click(await screen.findByRole("button", { name: "Connect Google Sheets" }));
    expect(await screen.findByText("Google Sheets is not available yet.")).toBeInTheDocument();
    expect(window.sessionStorage.getItem(RETURN_KEY)).toBeNull();
    expect(redirectToGoogle).not.toHaveBeenCalled();
  });

  it("any other start failure shows one curated message and saves nothing", async () => {
    grant.getGoogleSheetsGrantStatus.mockResolvedValue({ connected: false });
    grant.startGoogleSheetsGrant.mockRejectedValue(
      new grantService.GoogleSheetsGrantStartError("other"),
    );
    renderForm();
    fireEvent.click(await screen.findByRole("button", { name: "Connect Google Sheets" }));
    expect(
      await screen.findByText("Could not start the Google connection. Try again."),
    ).toBeInTheDocument();
    expect(window.sessionStorage.getItem(RETURN_KEY)).toBeNull();
  });

  it("Disconnect calls the route and the form returns to Connect", async () => {
    grant.disconnectGoogleSheetsGrant.mockResolvedValue(true);
    renderForm();
    fireEvent.click(await screen.findByRole("button", { name: "Disconnect" }));
    grant.getGoogleSheetsGrantStatus.mockResolvedValue({ connected: false });
    await waitFor(() => expect(grant.disconnectGoogleSheetsGrant).toHaveBeenCalledTimes(1));
    expect(
      await screen.findByRole("button", { name: "Connect Google Sheets" }),
    ).toBeInTheDocument();
  });
});

describe("GoogleSheetsSourceForm read failure after create", () => {
  const FETCH_ERROR =
    "Google Sheets is not connected. The source's owner can connect Google Sheets on the source's page, under Sources";

  beforeEach(() => {
    createMock.mockResolvedValue({ source: SOURCE, fetchError: FETCH_ERROR } as never);
  });

  async function createWithFailure() {
    const handlers = renderForm();
    await screen.findByText("Google Sheets is connected.");
    await fill();
    fireEvent.click(createButton());
    await screen.findByText(/Created, but the sheet could not be read yet:/);
    return handlers;
  }

  it("shows the server text as is, keeps the modal open, offers Close and never a second Create", async () => {
    const { onCreated, onClose } = await createWithFailure();
    expect(screen.getByRole("alert")).toHaveTextContent(FETCH_ERROR);
    expect(onCreated).toHaveBeenCalledWith("src-1");
    expect(onClose).not.toHaveBeenCalled();
    expect(screen.queryByRole("button", { name: "Create source" })).toBeNull();
    fireEvent.click(screen.getByRole("button", { name: "Close" }));
    expect(onClose).toHaveBeenCalledTimes(1);
    expect(createMock).toHaveBeenCalledTimes(1);
  });

  it("trusts the status route, never the fetchError text: a connected grant (even a revoked one) still offers Reconnect, not Connect", async () => {
    await createWithFailure();
    expect(screen.queryByRole("button", { name: "Connect Google Sheets" })).toBeNull();
    expect(screen.getByRole("button", { name: "Reconnect Google Sheets" })).toBeInTheDocument();
  });

  it("re-reads the status after the create: connected false adds Connect under the message", async () => {
    grant.getGoogleSheetsGrantStatus
      .mockResolvedValueOnce({ connected: true })
      .mockResolvedValue({ connected: false });
    renderForm();
    await screen.findByText("Google Sheets is connected.");
    await fill();
    fireEvent.click(createButton());
    await screen.findByText(/Created, but the sheet could not be read yet:/);
    expect(
      await screen.findByRole("button", { name: "Connect Google Sheets" }),
    ).toBeInTheDocument();
  });

  it("Reconnect saves the CREATED SOURCE, not the form values, then leaves for Google", async () => {
    grant.startGoogleSheetsGrant.mockResolvedValue("https://accounts.google.com/c");
    await createWithFailure();
    await act(async () => {
      fireEvent.click(screen.getByRole("button", { name: "Reconnect Google Sheets" }));
    });
    await waitFor(() => expect(redirectToGoogle).toHaveBeenCalled());
    const saved = JSON.parse(window.sessionStorage.getItem(RETURN_KEY) as string);
    expect(saved).toMatchObject({
      userId: "user-1",
      returnPath: "/sources?tab=1",
      createdSource: { id: "src-1", name: "Budget" },
    });
    expect(saved).not.toHaveProperty("values");
  });
});
