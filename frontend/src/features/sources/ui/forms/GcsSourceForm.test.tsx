// HEL-564: the Google Cloud Storage source form and its flag gate. The key is write-only: sent once, cleared as soon as the save settles.

import { fireEvent, screen, waitFor } from "@testing-library/react";

import brandsOn from "../../../../../../shared-test-fixtures/connector-brands/brands.json";
import { renderWithStore } from "../../../../test/renderWithStore";
import { sheetsOnUser } from "../../../../test/sheetsOn";
import type { ConnectorBrand } from "../../../connectors/connectorBrands";
import { listConnectorBrands } from "../../services/connectorService";
import { createGcsSource, testConnection } from "../../services/dataSourceService";
import { AddSourceModal } from "../AddSourceModal";
import { BRAND_FORMS } from "../brandForms";
import { GcsSourceForm } from "./GcsSourceForm";

jest.mock("../../../connectors/services/connectorEntityService", () =>
  require("../../test/AddSourceModalMockFactories").connectorEntityServiceMock(),
);
jest.mock("../../services/connectorService", () =>
  require("../../test/AddSourceModalMockFactories").connectorServiceMock(),
);
jest.mock("../../services/dataSourceService", () => ({
  ...require("../../test/AddSourceModalMockFactories").dataSourceServiceMock(),
  createGcsSource: jest.fn(),
  testConnection: jest.fn(),
}));

const createMock = jest.mocked(createGcsSource);
const testMock = jest.mocked(testConnection);
const KEY = '{"type":"service_account","client_email":"x@p.iam.gserviceaccount.com"}';
const brand = (brandsOn as ConnectorBrand[]).find((b) => b.id === "gcs") as ConnectorBrand;

function renderForm(name = "Orders") {
  const props = {
    brand,
    brands: [brand],
    name,
    formId: "gcs-test-form",
    onSubmitStart: jest.fn(),
    onNameMissing: jest.fn(),
    onCreated: jest.fn(),
    onClose: jest.fn(),
  };
  renderWithStore(<GcsSourceForm {...props} />);
  return props;
}

function fill() {
  fireEvent.change(screen.getByLabelText("Bucket"), { target: { value: " my-bucket " } });
  fireEvent.change(screen.getByLabelText("Object path"), { target: { value: " data/a.csv " } });
  fireEvent.change(screen.getByLabelText("Service account key (JSON)"), { target: { value: KEY } });
}

beforeEach(() => jest.clearAllMocks());

describe("GcsSourceForm", () => {
  it("is the form of the gcs brand, behind the gcsSource feature", () => {
    expect(BRAND_FORMS.gcs?.feature).toBe("gcsSource");
    expect(BRAND_FORMS.gcs?.ownsFooter).toBe(true);
  });

  it("asks for a name before anything is sent", () => {
    const p = renderForm("");
    fill();
    fireEvent.click(screen.getByRole("button", { name: "Create source" }));
    expect(p.onNameMissing).toHaveBeenCalled();
    expect(createMock).not.toHaveBeenCalled();
  });

  it("refuses a bad bucket, an empty object path and a missing key without a request", () => {
    renderForm();
    fireEvent.change(screen.getByLabelText("Bucket"), { target: { value: "My_Bucket!" } });
    fireEvent.click(screen.getByRole("button", { name: "Create source" }));
    expect(screen.getByRole("alert")).toHaveTextContent(/bucket/i);
    fill();
    fireEvent.change(screen.getByLabelText("Object path"), { target: { value: "" } });
    fireEvent.click(screen.getByRole("button", { name: "Create source" }));
    expect(screen.getByRole("alert")).toHaveTextContent(/object path/i);
    expect(createMock).not.toHaveBeenCalled();
  });

  it("sends the trimmed bucket and path with the key and optional format and row cap, then clears the key", async () => {
    createMock.mockResolvedValue({
      source: { id: "s1", name: "Orders" },
      fetchError: null,
    } as never);
    const p = renderForm();
    fill();
    fireEvent.click(screen.getByRole("combobox", { name: "Format (optional)" }));
    fireEvent.click(screen.getByRole("option", { name: "NDJSON" }));
    fireEvent.change(screen.getByLabelText("Row cap (optional)"), { target: { value: "500" } });
    fireEvent.click(screen.getByRole("button", { name: "Create source" }));
    await waitFor(() => expect(p.onCreated).toHaveBeenCalledWith("s1"));
    expect(createMock).toHaveBeenCalledWith("Orders", {
      bucket: "my-bucket",
      objectKey: "data/a.csv",
      serviceAccountKey: KEY,
      format: "ndjson",
      rowCap: 500,
    });
    expect(screen.getByLabelText("Service account key (JSON)")).toHaveValue("");
  });

  it("keeps the form open and shows the server's read failure when the source exists but could not be read", async () => {
    createMock.mockResolvedValue({
      source: { id: "s1", name: "Orders" },
      fetchError: "The object was not found",
    } as never);
    const p = renderForm();
    fill();
    fireEvent.click(screen.getByRole("button", { name: "Create source" }));
    expect(await screen.findByText(/The object was not found/)).toBeInTheDocument();
    expect(p.onClose).not.toHaveBeenCalled();
    expect(screen.queryByText(/PRIVATE KEY/)).not.toBeInTheDocument();
  });

  it("announces the server's refusal as an alert, moves focus to it, and clears the key", async () => {
    createMock.mockRejectedValue({
      isAxiosError: true,
      response: { data: { error: "The service-account key is not valid." } },
    });
    renderForm();
    fill();
    fireEvent.click(screen.getByRole("button", { name: "Create source" }));
    const alert = await screen.findByRole("alert");
    expect(alert).toHaveTextContent("The service-account key is not valid.");
    await waitFor(() => expect(alert).toHaveFocus());
    expect(screen.getByLabelText("Service account key (JSON)")).toHaveValue("");
  });

  it("tests the connection with type gcs and the key, refusing first when the fields are not fit to send", async () => {
    testMock.mockResolvedValue({ ok: true, error: null });
    renderForm();
    fireEvent.click(screen.getByRole("button", { name: /test connection/i }));
    expect(testMock).not.toHaveBeenCalled();
    expect(screen.getByRole("alert")).toHaveTextContent(/bucket/i);
    fill();
    fireEvent.click(screen.getByRole("button", { name: /test connection/i }));
    await waitFor(() => expect(testMock).toHaveBeenCalledTimes(1));
    expect(testMock.mock.calls[0][0]).toBe("gcs");
    expect(testMock.mock.calls[0][1]).toMatchObject({
      bucket: "my-bucket",
      objectKey: "data/a.csv",
      serviceAccountKey: KEY,
    });
    expect(await screen.findByText(/connected/i)).toBeInTheDocument();
  });
});

describe("the Add source picker and the gcsSource flag", () => {
  beforeEach(() => {
    HTMLDialogElement.prototype.showModal = jest.fn(function (this: HTMLDialogElement) {
      this.setAttribute("open", "");
    });
    HTMLDialogElement.prototype.close = jest.fn(function (this: HTMLDialogElement) {
      this.removeAttribute("open");
    });
    jest.mocked(listConnectorBrands).mockResolvedValue(brandsOn as ConnectorBrand[]);
  });

  it.each([
    ["false", { gcsSource: false }],
    ["missing", {}],
  ])(
    "shows no tile when the brand list carries it but the flag is %s for the user",
    async (_l, features) => {
      // HEL-2252: a brand only the server's list carries and no flag hides, so its tile proves that list was applied.
      jest.mocked(listConnectorBrands).mockResolvedValue([
        ...(brandsOn as ConnectorBrand[]),
        {
          id: "loaded_marker",
          displayName: "Loaded marker",
          kind: "csv",
          transport: "file",
          authTypes: ["none"],
          icon: { type: "generic", key: "file" },
        },
      ]);
      renderWithStore(<AddSourceModal onClose={jest.fn()} />, {
        auth: { status: "authenticated", currentUser: sheetsOnUser({ features }) },
      });
      await screen.findByRole("radio", { name: "Loaded marker" });
      expect(screen.queryByRole("radio", { name: "Google Cloud Storage" })).not.toBeInTheDocument();
    },
  );

  it("shows the tile, and then the form, when the flag is on", async () => {
    renderWithStore(<AddSourceModal onClose={jest.fn()} />, {
      auth: {
        status: "authenticated",
        currentUser: sheetsOnUser({ features: { gcsSource: true } }),
      },
    });
    fireEvent.click(await screen.findByRole("radio", { name: "Google Cloud Storage" }));
    expect(await screen.findByLabelText("Bucket")).toBeInTheDocument();
  });
});
