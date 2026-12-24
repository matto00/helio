import { fireEvent, screen, waitFor } from "@testing-library/react";

import brandsOn from "../../../../../shared-test-fixtures/connector-brands/brands.json";
import { FALLBACK_CONNECTOR_BRANDS, type ConnectorBrand } from "../../connectors/connectorBrands";
// HEL-2216 set-up: the client shows the Sheets tile only for a user the flag is on for, so these specs render as one.
import { renderWithSheetsOn as renderWithStore, sheetsOnUser } from "../../../test/sheetsOn";
import { listConnectorBrands as listConnectorBrandsRequest } from "../services/connectorService";
import { inferFromJson as inferFromJsonRequest } from "../services/dataSourceService";
import * as grantService from "../googleSheets/googleSheetsGrantService";
import { AddSourceModal } from "./AddSourceModal";

jest.mock("../../connectors/services/connectorEntityService", () =>
  require("../test/AddSourceModalMockFactories").connectorEntityServiceMock(),
);
jest.mock("../services/connectorService", () =>
  require("../test/AddSourceModalMockFactories").connectorServiceMock(),
);
jest.mock("../services/dataSourceService", () =>
  require("../test/AddSourceModalMockFactories").dataSourceServiceMock(),
);

// HEL-514: the Sheets form reads GET /api/google-sheets/oauth on mount.
jest.mock("../googleSheets/googleSheetsGrantService", () => ({
  ...jest.requireActual("../googleSheets/googleSheetsGrantService"),
  getGoogleSheetsGrantStatus: jest.fn(() => Promise.resolve({ connected: false })),
}));

const listConnectorBrandsMock = jest.mocked(listConnectorBrandsRequest);

describe("AddSourceModal brand picker (HEL-2181)", () => {
  beforeEach(() => {
    HTMLDialogElement.prototype.showModal = jest.fn(function (this: HTMLDialogElement) {
      this.setAttribute("open", "");
    });
    HTMLDialogElement.prototype.close = jest.fn(function (this: HTMLDialogElement) {
      this.removeAttribute("open");
      this.dispatchEvent(new Event("close"));
    });
  });

  it("loads the brands once and mounts the picker once, above the name field", async () => {
    listConnectorBrandsMock.mockClear();
    renderWithStore(<AddSourceModal onClose={jest.fn()} />);
    await waitFor(() => expect(listConnectorBrandsMock).toHaveBeenCalledTimes(1));
    expect(screen.getAllByRole("radiogroup", { name: "Source type" })).toHaveLength(1);
    const group = screen.getByRole("radiogroup", { name: "Source type" });
    const name = screen.getByLabelText("Source name");
    expect(group.compareDocumentPosition(name) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy();
  });

  it("arrowing CSV to Manual to SQL keeps focus on the newly checked tile and shows each form", async () => {
    renderWithStore(<AddSourceModal onClose={jest.fn()} />);
    fireEvent.click(await screen.findByRole("radio", { name: "CSV File" }));
    const csv = screen.getByRole("radio", { name: "CSV File" });
    csv.focus();
    fireEvent.keyDown(csv, { key: "ArrowRight" });
    const manual = screen.getByRole("radio", { name: "Manual" });
    expect(manual).toHaveAttribute("aria-checked", "true");
    expect(manual).toHaveFocus();
    fireEvent.keyDown(manual, { key: "ArrowRight" });
    const sql = screen.getByRole("radio", { name: "SQL Database" });
    expect(sql).toHaveAttribute("aria-checked", "true");
    expect(sql).toHaveFocus();
    expect(screen.getByRole("group", { name: "Database dialect" })).toBeInTheDocument();
  });

  it("shows the form of the selected brand's kind, not of its id", async () => {
    listConnectorBrandsMock.mockResolvedValueOnce([
      ...FALLBACK_CONNECTOR_BRANDS,
      {
        // HEL-514 3.1: a non-generic brand of a kind that is NOT rest_api, so a lookup by kind (or one that falls back to
        // rest_api when the id is not a kind) shows the wrong form and this test goes red.
        id: "acme_db",
        displayName: "Acme DB",
        kind: "sql",
        transport: "sql",
        authTypes: ["basic"],
        icon: { type: "generic", key: "database" },
      },
    ]);
    renderWithStore(<AddSourceModal onClose={jest.fn()} />);
    fireEvent.click(await screen.findByRole("radio", { name: "Acme DB" }));
    expect(screen.getByRole("radio", { name: "Acme DB" })).toHaveAttribute("aria-checked", "true");
    expect(screen.getByRole("group", { name: "Database dialect" })).toBeInTheDocument();
    expect(screen.queryByLabelText("Endpoint path")).not.toBeInTheDocument();
    fireEvent.click(screen.getByRole("radio", { name: "CSV File" }));
    expect(screen.queryByRole("group", { name: "Database dialect" })).not.toBeInTheDocument();
    fireEvent.click(screen.getByRole("radio", { name: "Acme DB" }));
    expect(screen.getByRole("group", { name: "Database dialect" })).toBeInTheDocument();
  });

  describe("the Google Sheets brand (HEL-514 3.4)", () => {
    beforeEach(() => {
      // HEL-2216 D2b set-up: the server's list for a user Sheets is ON for (the fallback no longer carries it).
      listConnectorBrandsMock.mockResolvedValue(brandsOn as ConnectorBrand[]);
    });

    it("selecting the tile shows the Sheets form and its own Create, with no Preview schema footer", async () => {
      renderWithStore(<AddSourceModal onClose={jest.fn()} />);
      fireEvent.click(await screen.findByRole("radio", { name: "Google Sheets" }));
      expect(screen.getByLabelText("Spreadsheet")).toBeInTheDocument();
      expect(screen.getByLabelText("Tab")).toBeInTheDocument();
      expect(screen.getByLabelText("Range")).toBeInTheDocument();
      expect(screen.getByRole("button", { name: "Create source" })).toBeInTheDocument();
      expect(screen.queryByRole("button", { name: "Preview schema" })).not.toBeInTheDocument();
      expect(screen.queryByLabelText("Endpoint path")).not.toBeInTheDocument();
    });

    it("Enter in a field of the Sheets form does not run the preview", async () => {
      renderWithStore(<AddSourceModal onClose={jest.fn()} />);
      fireEvent.click(await screen.findByRole("radio", { name: "Google Sheets" }));
      fireEvent.change(screen.getByLabelText("Source name"), { target: { value: "Budget" } });
      for (const label of ["Source name", "Spreadsheet", "Tab", "Range"]) {
        fireEvent.keyDown(screen.getByLabelText(label), { key: "Enter", code: "Enter" });
        fireEvent.keyPress(screen.getByLabelText(label), {
          key: "Enter",
          code: "Enter",
          charCode: 13,
        });
      }
      expect(jest.mocked(inferFromJsonRequest)).not.toHaveBeenCalled();
      expect(
        screen.queryByText("Review the inferred fields.", { exact: false }),
      ).not.toBeInTheDocument();
      expect(screen.getByLabelText("Spreadsheet")).toBeInTheDocument();
    });

    it("'Name is required.' shows at the name field, above the rest of the form (a phone user sees it)", async () => {
      jest
        .mocked(grantService.getGoogleSheetsGrantStatus)
        .mockResolvedValue({ connected: true } as never);
      renderWithStore(<AddSourceModal onClose={jest.fn()} />);
      fireEvent.click(await screen.findByRole("radio", { name: "Google Sheets" }));
      const create = await screen.findByRole("button", { name: "Create source" });
      await waitFor(() => expect(create).toBeEnabled());
      fireEvent.click(create);
      const message = await screen.findByText("Name is required.");
      const name = screen.getByLabelText("Source name");
      expect(name.compareDocumentPosition(message) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy();
      expect(
        message.compareDocumentPosition(screen.getByLabelText("Spreadsheet")) &
          Node.DOCUMENT_POSITION_FOLLOWING,
      ).toBeTruthy();
      // The name field is linked to its message.
      expect(name.getAttribute("aria-describedby")).toBe(message.id);
      expect(message.id).not.toBe("");
      jest
        .mocked(grantService.getGoogleSheetsGrantStatus)
        .mockResolvedValue({ connected: false } as never);
    });

    it("the name field belongs to the Sheets <form> (Enter in it submits), and 'Name is required.' goes away when a name is typed", async () => {
      jest
        .mocked(grantService.getGoogleSheetsGrantStatus)
        .mockResolvedValue({ connected: true } as never);
      renderWithStore(<AddSourceModal onClose={jest.fn()} />);
      fireEvent.click(await screen.findByRole("radio", { name: "Google Sheets" }));
      const create = await screen.findByRole("button", { name: "Create source" });
      await waitFor(() => expect(create).toBeEnabled());
      expect(screen.getByLabelText("Source name")).toHaveAttribute(
        "form",
        create.closest("form")?.id,
      );
      fireEvent.click(create);
      await screen.findByText("Name is required.");
      fireEvent.change(screen.getByLabelText("Source name"), { target: { value: "Orders" } });
      expect(screen.queryByText("Name is required.")).toBeNull();
      expect(screen.getByLabelText("Source name")).not.toHaveAttribute("aria-invalid", "true");
      jest
        .mocked(grantService.getGoogleSheetsGrantStatus)
        .mockResolvedValue({ connected: false } as never);
    });

    it("another tile's message does not stay under the Sheets name field", async () => {
      renderWithStore(<AddSourceModal onClose={jest.fn()} />);
      fireEvent.click(await screen.findByRole("radio", { name: "Text/Markdown" }));
      fireEvent.click(await screen.findByRole("button", { name: /Create source|Create/ }));
      await screen.findByText(/required/i);
      fireEvent.click(screen.getByRole("radio", { name: "Google Sheets" }));
      expect(screen.queryByText(/is required/i)).toBeNull();
    });

    it("switching to another tile leaves the Sheets form, and back again shows it empty", async () => {
      renderWithStore(<AddSourceModal onClose={jest.fn()} />);
      fireEvent.click(await screen.findByRole("radio", { name: "Google Sheets" }));
      fireEvent.change(screen.getByLabelText("Spreadsheet"), { target: { value: "abc" } });
      fireEvent.click(screen.getByRole("radio", { name: "CSV File" }));
      expect(screen.queryByLabelText("Spreadsheet")).not.toBeInTheDocument();
      fireEvent.click(screen.getByRole("radio", { name: "Google Sheets" }));
      expect((screen.getByLabelText("Spreadsheet") as HTMLInputElement).value).toBe("");
    });

    it("the generic REST tile still shows the REST form and the Preview schema footer", async () => {
      renderWithStore(<AddSourceModal onClose={jest.fn()} />);
      await screen.findByRole("radio", { name: "Google Sheets" });
      expect(screen.getByLabelText("Endpoint path")).toBeInTheDocument();
      expect(screen.getByRole("button", { name: "Preview schema" })).toBeInTheDocument();
    });
  });

  // The fallback carries no brand a flag can hide (Google Sheets since HEL-2216, BigQuery since HEL-2252), so it is 7 tiles.
  it("keeps the 7 fallback tiles when the brand fetch fails", async () => {
    listConnectorBrandsMock.mockRejectedValueOnce(new Error("network error"));
    renderWithStore(<AddSourceModal onClose={jest.fn()} />);
    await waitFor(() => expect(listConnectorBrandsMock).toHaveBeenCalled());
    expect(screen.getAllByRole("radio")).toHaveLength(7);
  });

  it("renders the 7 fallback tiles before the fetch resolves", () => {
    listConnectorBrandsMock.mockReturnValueOnce(new Promise(() => {}));
    renderWithStore(<AddSourceModal onClose={jest.fn()} />);
    expect(screen.getAllByRole("radio")).toHaveLength(7);
  });

  it("shows the BigQuery form, with no Preview schema footer, for the BigQuery tile", async () => {
    // HEL-2252 set-up: a user the BigQuery flag is on for.
    renderWithStore(<AddSourceModal onClose={jest.fn()} />, {
      auth: {
        status: "authenticated",
        currentUser: sheetsOnUser({ features: { googleSheets: true, bigquerySource: true } }),
      },
    });
    fireEvent.click(await screen.findByRole("radio", { name: "Google BigQuery" }));
    expect(screen.getByLabelText("Project ID")).toBeInTheDocument();
    expect(screen.getByLabelText("Service account key (JSON)")).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "Preview schema" })).not.toBeInTheDocument();
  });
});
