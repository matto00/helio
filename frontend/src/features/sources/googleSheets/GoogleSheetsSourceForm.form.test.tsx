// HEL-514 final gate: the Google Sheets form is a real <form> (Enter submits like every other Add source form), marks the empty Tab
// and Range at their fields, and shows the read-failure state as an announced, focused banner.

import { act, fireEvent, screen, waitFor } from "@testing-library/react";

import { fetchConnectors } from "../../connectors/services/connectorEntityService";
import type { GoogleSheetsSourceForm } from "./GoogleSheetsSourceForm";
import {
  SOURCE,
  sheetsConnector,
  URL_INPUT,
  createButton,
  createMock,
  fill,
  grant,
  renderForm,
  setUpSheetsFormMocks,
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

// HEL-514 final gate: a real <form>, so Enter submits like every other Add source form, and an accessible read-failure state.
describe("GoogleSheetsSourceForm is a real form", () => {
  beforeEach(() => {
    HTMLDialogElement.prototype.showModal = jest.fn(function (this: HTMLDialogElement) {
      this.setAttribute("open", "");
    });
    HTMLDialogElement.prototype.close = jest.fn(function (this: HTMLDialogElement) {
      this.removeAttribute("open");
    });
  });

  it("renders a <form> with the given id whose submit button is Create, and every other button is type=button", async () => {
    renderForm();
    await screen.findByText("Google Sheets is connected.");
    const form = sheetsForm();
    expect(form.tagName).toBe("FORM");
    expect(createButton()).toHaveAttribute("type", "submit");
    expect(form.contains(createButton())).toBe(true);
    for (const b of Array.from(form.querySelectorAll("button"))) {
      if (b !== createButton()) expect(b).toHaveAttribute("type", "button");
    }
    expect(form.querySelectorAll("form")).toHaveLength(0);
  });

  it("submitting with valid fields creates exactly one source, and tells the modal the submit started", async () => {
    const { onSubmitStart } = renderForm();
    await screen.findByText("Google Sheets is connected.");
    await fill();
    fireEvent.submit(sheetsForm());
    fireEvent.submit(sheetsForm());
    await waitFor(() => expect(createMock).toHaveBeenCalledTimes(1));
    expect(onSubmitStart).toHaveBeenCalled();
  });

  it("submitting with invalid fields shows the errors and sends nothing", async () => {
    renderForm();
    await screen.findByText("Google Sheets is connected.");
    fireEvent.submit(sheetsForm());
    expect(await screen.findByText(/spreadsheet ID or a Google Sheets link/i)).toBeInTheDocument();
    expect(createMock).not.toHaveBeenCalled();
  });

  it("a submit while a create is in flight does nothing", async () => {
    let resolveCreate: (v: never) => void = () => {};
    createMock.mockReturnValue(new Promise<never>((r) => (resolveCreate = r)));
    renderForm();
    await screen.findByText("Google Sheets is connected.");
    await fill();
    fireEvent.submit(sheetsForm());
    await waitFor(() => expect(createMock).toHaveBeenCalledTimes(1));
    fireEvent.submit(sheetsForm());
    expect(createMock).toHaveBeenCalledTimes(1);
    resolveCreate({ source: SOURCE } as never);
  });

  it("a submit with no grant does nothing", async () => {
    grant.getGoogleSheetsGrantStatus.mockResolvedValue({ connected: false });
    renderForm();
    await fill();
    await screen.findByRole("button", { name: "Connect Google Sheets" });
    fireEvent.submit(sheetsForm());
    expect(createMock).not.toHaveBeenCalled();
  });

  it("a submit once the source exists does nothing (the form is gone, and nothing else submits)", async () => {
    createMock.mockResolvedValue({ source: SOURCE, fetchError: "x" } as never);
    renderForm();
    await screen.findByText("Google Sheets is connected.");
    await fill();
    fireEvent.submit(sheetsForm());
    await screen.findByText(/Created, but the sheet could not be read yet/);
    expect(sheetsForm()).toBeNull();
    expect(createMock).toHaveBeenCalledTimes(1);
  });

  it("submitting the portalled Add connector modal does not submit the Sheets form", async () => {
    renderForm();
    await screen.findByText("Google Sheets is connected.");
    await fill();
    fireEvent.click(screen.getByRole("combobox", { name: "Connector" }));
    fireEvent.click(await screen.findByRole("option", { name: "+ Create new Connector" }));
    const dialog = await screen.findByRole("dialog", { name: "Add connector", hidden: true });
    fireEvent.submit(dialog.querySelector("form") as HTMLFormElement);
    expect(createMock).not.toHaveBeenCalled();
    expect(screen.queryByText(/Tab and range are required|Name is required/)).toBeNull();
  });

  it("an empty tab and an empty range are marked and explained at their own fields", async () => {
    renderForm();
    await screen.findByText("Google Sheets is connected.");
    fireEvent.change(screen.getByLabelText("Spreadsheet"), { target: { value: URL_INPUT } });
    fireEvent.click(screen.getByRole("combobox", { name: "Connector" }));
    fireEvent.click(await screen.findByRole("option", { name: /Acme sheet connector/ }));
    fireEvent.submit(sheetsForm());
    expect(screen.getByLabelText("Tab")).toHaveAttribute("aria-invalid", "true");
    expect(screen.getByLabelText("Range")).toHaveAttribute("aria-invalid", "true");
    expect(screen.getByText("Tab is required.")).toBeInTheDocument();
    expect(screen.getByText("Range is required.")).toBeInTheDocument();
    expect(createMock).not.toHaveBeenCalled();
    fireEvent.change(screen.getByLabelText("Tab"), { target: { value: "Sheet1" } });
    expect(screen.queryByText("Tab is required.")).toBeNull();
  });
});

describe("GoogleSheetsSourceForm read-failure state is announced and focused", () => {
  const FETCH_ERROR = "server said: range is bad";

  async function failedCreate(
    props: Partial<React.ComponentProps<typeof GoogleSheetsSourceForm>> = {},
  ) {
    createMock.mockResolvedValue({ source: SOURCE, fetchError: FETCH_ERROR } as never);
    renderForm(props);
    await screen.findByText("Google Sheets is connected.");
    await fill();
    fireEvent.submit(sheetsForm());
    return screen.findByRole("alert");
  }

  it("shows the sentence and the server text as is in one alert banner", async () => {
    const alert = await failedCreate();
    expect(alert).toHaveTextContent("Created, but the sheet could not be read yet:");
    expect(alert).toHaveTextContent(FETCH_ERROR);
  });

  it("moves focus into the new state", async () => {
    await failedCreate();
    const region = screen.getByRole("group", { name: "Source created, not yet read" });
    await waitFor(() => expect(region).toHaveFocus());
  });
});

describe("GoogleSheetsSourceForm field errors are marked and linked to their fields", () => {
  const describedBy = (el: HTMLElement) =>
    (el.getAttribute("aria-describedby") ?? "")
      .split(" ")
      .map((id) => document.getElementById(id)?.textContent)
      .join(" ");

  it("a bad spreadsheet value marks the field invalid and links its message", async () => {
    renderForm();
    await screen.findByText("Google Sheets is connected.");
    fireEvent.change(screen.getByLabelText("Spreadsheet"), { target: { value: "not a sheet!" } });
    fireEvent.submit(sheetsForm());
    const field = screen.getByLabelText("Spreadsheet");
    expect(field).toHaveAttribute("aria-invalid", "true");
    expect(describedBy(field)).toMatch(/spreadsheet ID or a Google Sheets link/i);
    fireEvent.change(field, { target: { value: "abc" } });
    expect(field).not.toHaveAttribute("aria-invalid");
  });

  it("empty Tab and Range link their messages", async () => {
    renderForm();
    await screen.findByText("Google Sheets is connected.");
    fireEvent.change(screen.getByLabelText("Spreadsheet"), { target: { value: URL_INPUT } });
    fireEvent.click(screen.getByRole("combobox", { name: "Connector" }));
    fireEvent.click(await screen.findByRole("option", { name: /Acme sheet connector/ }));
    fireEvent.submit(sheetsForm());
    expect(describedBy(screen.getByLabelText("Tab"))).toContain("Tab is required.");
    expect(describedBy(screen.getByLabelText("Range"))).toContain("Range is required.");
  });
});

// HEL-514 final gate (probe-confirmed): after the return from Google the restored connector id is set at once, but the connector is
// looked up in a list that may still be loading. Create must wait for the list, not claim that a connector is missing.
describe("GoogleSheetsSourceForm with a restored connector while the connector list loads", () => {
  const INITIAL = { connectorId: "conn-1", spreadsheet: URL_INPUT, tab: "Sheet1", range: "A1:D20" };

  it("keeps Create disabled, says the connector is loading, and sends nothing on Enter, until the list has loaded", async () => {
    let resolveList: (v: never) => void = () => {};
    jest
      .mocked(fetchConnectors)
      .mockReturnValue(new Promise<never>((r) => (resolveList = r as (v: never) => void)));
    renderForm({ initial: INITIAL });
    await screen.findByText("Google Sheets is connected.");
    expect(createButton()).toBeDisabled();
    expect(screen.getByText(/Loading your selected connector/)).toBeInTheDocument();
    fireEvent.submit(sheetsForm());
    expect(screen.queryByText("A Connector is required.")).toBeNull();
    expect(createMock).not.toHaveBeenCalled();
    await act(async () => resolveList([sheetsConnector] as never));
    await waitFor(() => expect(createButton()).toBeEnabled());
    expect(screen.queryByText(/Loading your selected connector/)).toBeNull();
    fireEvent.submit(sheetsForm());
    await waitFor(() => expect(createMock).toHaveBeenCalledTimes(1));
  });

  it("says a connector is required once the list has loaded and the saved connector is gone", async () => {
    jest.mocked(fetchConnectors).mockResolvedValue([]);
    renderForm({ initial: INITIAL });
    await screen.findByText("Google Sheets is connected.");
    await waitFor(() => expect(createButton()).toBeEnabled());
    fireEvent.submit(sheetsForm());
    expect(await screen.findByText("A Connector is required.")).toBeInTheDocument();
    expect(createMock).not.toHaveBeenCalled();
  });

  it("explains a failed list load instead of claiming a connector is missing", async () => {
    jest.mocked(fetchConnectors).mockRejectedValue(new Error("down"));
    renderForm({ initial: INITIAL });
    await screen.findByText("Google Sheets is connected.");
    await waitFor(() => expect(createButton()).toBeEnabled());
    fireEvent.submit(sheetsForm());
    expect(await screen.findByText(/could not be loaded\. Use Retry/)).toBeInTheDocument();
    expect(screen.queryByText("A Connector is required.")).toBeNull();
    expect(createMock).not.toHaveBeenCalled();
  });
});

describe("GoogleSheetsSourceForm read-bound hint", () => {
  it("tells the user the first row names the columns and that up to 1,000 rows are read (SourceReadLimits.DefaultRowCap)", async () => {
    renderForm();
    await screen.findByText("Google Sheets is connected.");
    expect(
      screen.getByText("The first row names the columns. Up to 1,000 rows are read."),
    ).toBeInTheDocument();
  });
});
