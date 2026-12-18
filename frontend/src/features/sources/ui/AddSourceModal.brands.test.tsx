import { fireEvent, screen, waitFor } from "@testing-library/react";

import { FALLBACK_CONNECTOR_BRANDS } from "../../connectors/connectorBrands";
import { renderWithStore } from "../../../test/renderWithStore";
import { listConnectorBrands as listConnectorBrandsRequest } from "../services/connectorService";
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
        id: "acme_api",
        displayName: "Acme API",
        kind: "rest_api",
        transport: "http",
        authTypes: ["bearer"],
        icon: { type: "generic", key: "globe" },
      },
    ]);
    renderWithStore(<AddSourceModal onClose={jest.fn()} />);
    fireEvent.click(await screen.findByRole("radio", { name: "Acme API" }));
    fireEvent.click(screen.getByRole("radio", { name: "CSV File" }));
    expect(screen.queryByLabelText("Endpoint path")).not.toBeInTheDocument();
    fireEvent.click(screen.getByRole("radio", { name: "Acme API" }));
    expect(screen.getByRole("radio", { name: "Acme API" })).toHaveAttribute("aria-checked", "true");
    expect(screen.getByLabelText("Endpoint path")).toBeInTheDocument();
  });

  it("keeps the 8 fallback tiles when the brand fetch fails", async () => {
    listConnectorBrandsMock.mockRejectedValueOnce(new Error("network error"));
    renderWithStore(<AddSourceModal onClose={jest.fn()} />);
    await waitFor(() => expect(listConnectorBrandsMock).toHaveBeenCalled());
    expect(screen.getAllByRole("radio")).toHaveLength(8);
  });

  it("renders the 8 fallback tiles before the fetch resolves", () => {
    listConnectorBrandsMock.mockReturnValueOnce(new Promise(() => {}));
    renderWithStore(<AddSourceModal onClose={jest.fn()} />);
    expect(screen.getAllByRole("radio")).toHaveLength(8);
  });

  it("shows the BigQuery form, with no Preview schema footer, for the BigQuery tile", async () => {
    renderWithStore(<AddSourceModal onClose={jest.fn()} />);
    fireEvent.click(await screen.findByRole("radio", { name: "Google BigQuery" }));
    expect(screen.getByLabelText("Project ID")).toBeInTheDocument();
    expect(screen.getByLabelText("Service account key (JSON)")).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "Preview schema" })).not.toBeInTheDocument();
  });
});
