// HEL-568: the Amazon S3 source form and its flag gate. The access key id and secret are write-only: sent once, cleared as soon as the save settles,
// the secret is a password input, and no response ever puts either back on screen.

import { fireEvent, screen, waitFor } from "@testing-library/react";

import brandsOn from "../../../../../../shared-test-fixtures/connector-brands/brands.json";
import { renderWithStore } from "../../../../test/renderWithStore";
import { sheetsOnUser } from "../../../../test/sheetsOn";
import type { ConnectorBrand } from "../../../connectors/connectorBrands";
import { listConnectorBrands } from "../../services/connectorService";
import { createS3Source, testConnection } from "../../services/dataSourceService";
import { AddSourceModal } from "../AddSourceModal";
import { BRAND_FORMS } from "../brandForms";
import { S3SourceForm } from "./S3SourceForm";

jest.mock("../../../connectors/services/connectorEntityService", () =>
  require("../../test/AddSourceModalMockFactories").connectorEntityServiceMock(),
);
jest.mock("../../services/connectorService", () =>
  require("../../test/AddSourceModalMockFactories").connectorServiceMock(),
);
jest.mock("../../services/dataSourceService", () => ({
  ...require("../../test/AddSourceModalMockFactories").dataSourceServiceMock(),
  createS3Source: jest.fn(),
  testConnection: jest.fn(),
}));

const createMock = jest.mocked(createS3Source);
const testMock = jest.mocked(testConnection);
const KEY_ID = "AKIAIOSFODNN7EXAMPLE";
const SECRET = "wJalrXUtnFEMI/K7MDENG/bPxRfiCYEXAMPLEKEY";
const brand = (brandsOn as ConnectorBrand[]).find((b) => b.id === "s3") as ConnectorBrand;

function renderForm(name = "Orders") {
  const props = {
    brand,
    brands: [brand],
    name,
    formId: "s3-test-form",
    onSubmitStart: jest.fn(),
    onNameMissing: jest.fn(),
    onCreated: jest.fn(),
    onClose: jest.fn(),
  };
  renderWithStore(<S3SourceForm {...props} />);
  return props;
}

function fill() {
  fireEvent.change(screen.getByLabelText("Bucket"), { target: { value: " my-bucket " } });
  fireEvent.change(screen.getByLabelText("Object path"), { target: { value: " data/a.csv " } });
  fireEvent.change(screen.getByLabelText("Region"), { target: { value: " eu-west-1 " } });
  fireEvent.change(screen.getByLabelText("Access key ID"), { target: { value: KEY_ID } });
  fireEvent.change(screen.getByLabelText("Secret access key"), { target: { value: SECRET } });
}

beforeEach(() => jest.clearAllMocks());

describe("S3SourceForm", () => {
  it("is the form of the s3 brand, behind the s3Source feature, with a generic icon and a plain label", () => {
    expect(BRAND_FORMS.s3?.feature).toBe("s3Source");
    expect(BRAND_FORMS.s3?.ownsFooter).toBe(true);
    expect(brand.displayName).toBe("Amazon S3");
    expect(brand.icon).toEqual({ type: "generic", key: "hard-drive" });
  });

  it("asks for a name before anything is sent", () => {
    const p = renderForm("");
    fill();
    fireEvent.click(screen.getByRole("button", { name: "Create source" }));
    expect(p.onNameMissing).toHaveBeenCalled();
    expect(createMock).not.toHaveBeenCalled();
  });

  it("refuses a bad bucket, an empty path, a bad region, an endpoint that is not https and missing keys without a request", () => {
    renderForm();
    fireEvent.change(screen.getByLabelText("Bucket"), { target: { value: "My_Bucket!" } });
    fireEvent.click(screen.getByRole("button", { name: "Create source" }));
    expect(screen.getByRole("alert")).toHaveTextContent(/bucket/i);
    fill();
    fireEvent.change(screen.getByLabelText("Object path"), { target: { value: "" } });
    fireEvent.click(screen.getByRole("button", { name: "Create source" }));
    expect(screen.getByRole("alert")).toHaveTextContent(/object path/i);
    fill();
    fireEvent.change(screen.getByLabelText("Region"), { target: { value: "US EAST" } });
    fireEvent.click(screen.getByRole("button", { name: "Create source" }));
    expect(screen.getByRole("alert")).toHaveTextContent(/region/i);
    fill();
    fireEvent.change(screen.getByLabelText("Endpoint (optional)"), {
      target: { value: "http://minio.local:9000" },
    });
    fireEvent.click(screen.getByRole("button", { name: "Create source" }));
    expect(screen.getByRole("alert")).toHaveTextContent(/https/i);
    fireEvent.change(screen.getByLabelText("Endpoint (optional)"), { target: { value: "" } });
    fill();
    fireEvent.change(screen.getByLabelText("Access key ID"), { target: { value: "" } });
    fireEvent.click(screen.getByRole("button", { name: "Create source" }));
    expect(screen.getByRole("alert")).toHaveTextContent(/access key id/i);
    fill();
    fireEvent.change(screen.getByLabelText("Secret access key"), { target: { value: " " } });
    fireEvent.click(screen.getByRole("button", { name: "Create source" }));
    expect(screen.getByRole("alert")).toHaveTextContent(/secret access key/i);
    expect(createMock).not.toHaveBeenCalled();
  });

  it("keeps the secret in a password input and never prefills either key", () => {
    renderForm();
    expect(screen.getByLabelText("Secret access key")).toHaveAttribute("type", "password");
    expect(screen.getByLabelText("Secret access key")).toHaveValue("");
    expect(screen.getByLabelText("Access key ID")).toHaveValue("");
  });

  it("sends the trimmed fields with the keys and the optional endpoint, format and row cap, then clears both keys", async () => {
    createMock.mockResolvedValue({
      source: { id: "s1", name: "Orders" },
      fetchError: null,
    } as never);
    const p = renderForm();
    fill();
    fireEvent.change(screen.getByLabelText("Endpoint (optional)"), {
      target: { value: " https://minio.example.com:9443 " },
    });
    fireEvent.click(screen.getByRole("combobox", { name: "Format (optional)" }));
    fireEvent.click(screen.getByRole("option", { name: "NDJSON" }));
    fireEvent.change(screen.getByLabelText("Row cap (optional)"), { target: { value: "500" } });
    fireEvent.click(screen.getByRole("button", { name: "Create source" }));
    await waitFor(() => expect(p.onCreated).toHaveBeenCalledWith("s1"));
    expect(createMock).toHaveBeenCalledWith("Orders", {
      bucket: "my-bucket",
      objectKey: "data/a.csv",
      region: "eu-west-1",
      endpoint: "https://minio.example.com:9443",
      accessKeyId: KEY_ID,
      secretAccessKey: SECRET,
      format: "ndjson",
      rowCap: 500,
    });
    expect(screen.getByLabelText("Access key ID")).toHaveValue("");
    expect(screen.getByLabelText("Secret access key")).toHaveValue("");
  });

  it("keeps the form open and shows the server's read failure, never a key, when the source exists but could not be read", async () => {
    createMock.mockResolvedValue({
      source: { id: "s1", name: "Orders" },
      fetchError: "The object was not found: check the bucket name and the object path",
    } as never);
    const p = renderForm();
    fill();
    fireEvent.click(screen.getByRole("button", { name: "Create source" }));
    expect(await screen.findByText(/The object was not found/)).toBeInTheDocument();
    expect(p.onClose).not.toHaveBeenCalled();
    expect(screen.queryByText(SECRET)).not.toBeInTheDocument();
  });

  it("announces the server's refusal as an alert, moves focus to it, and clears the keys", async () => {
    createMock.mockRejectedValue({
      isAxiosError: true,
      response: { data: { error: "The access key is not valid." } },
    });
    renderForm();
    fill();
    fireEvent.click(screen.getByRole("button", { name: "Create source" }));
    const alert = await screen.findByRole("alert");
    expect(alert).toHaveTextContent("The access key is not valid.");
    await waitFor(() => expect(alert).toHaveFocus());
    expect(screen.getByLabelText("Secret access key")).toHaveValue("");
    expect(screen.getByLabelText("Access key ID")).toHaveValue("");
  });

  it("tests the connection with type s3 and the keys, refusing first when the fields are not fit to send", async () => {
    testMock.mockResolvedValue({ ok: true, error: null });
    renderForm();
    fireEvent.click(screen.getByRole("button", { name: /test connection/i }));
    expect(testMock).not.toHaveBeenCalled();
    expect(screen.getByRole("alert")).toHaveTextContent(/bucket/i);
    fill();
    fireEvent.click(screen.getByRole("button", { name: /test connection/i }));
    await waitFor(() => expect(testMock).toHaveBeenCalledTimes(1));
    expect(testMock.mock.calls[0][0]).toBe("s3");
    expect(testMock.mock.calls[0][1]).toMatchObject({
      bucket: "my-bucket",
      objectKey: "data/a.csv",
      accessKeyId: KEY_ID,
      secretAccessKey: SECRET,
    });
    expect(await screen.findByText(/connected/i)).toBeInTheDocument();
  });
});

describe("the Add source picker and the s3Source flag", () => {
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
    ["false", { s3Source: false }],
    ["missing", {}],
  ])(
    "shows no tile when the brand list carries it but the flag is %s for the user",
    async (_l, features) => {
      // A brand only the server's list carries and no flag hides, so its tile proves that list was applied.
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
      expect(screen.queryByRole("radio", { name: "Amazon S3" })).not.toBeInTheDocument();
    },
  );

  it("shows the tile, and then the form, when the flag is on", async () => {
    renderWithStore(<AddSourceModal onClose={jest.fn()} />, {
      auth: {
        status: "authenticated",
        currentUser: sheetsOnUser({ features: { s3Source: true } }),
      },
    });
    fireEvent.click(await screen.findByRole("radio", { name: "Amazon S3" }));
    expect(await screen.findByLabelText("Bucket")).toBeInTheDocument();
  });
});
