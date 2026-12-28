// HEL-542: the Snowflake source form and its flag gate. The private key is write-only: sent with a request, cleared as soon as a save settles,
// and no response ever puts it back on screen. Reads cost credits, so the form says so next to the query.

import { fireEvent, screen, waitFor } from "@testing-library/react";

import brandsOn from "../../../../../../shared-test-fixtures/connector-brands/brands.json";
import { renderWithStore } from "../../../../test/renderWithStore";
import { sheetsOnUser } from "../../../../test/sheetsOn";
import type { ConnectorBrand } from "../../../connectors/connectorBrands";
import { listConnectorBrands } from "../../services/connectorService";
import {
  createSnowflakeSource,
  inferSnowflakeSource,
  testConnection,
} from "../../services/dataSourceService";
import { AddSourceModal } from "../AddSourceModal";
import { BRAND_FORMS } from "../brandForms";
import { SnowflakeForm } from "./SnowflakeForm";

jest.mock("../../../connectors/services/connectorEntityService", () =>
  require("../../test/AddSourceModalMockFactories").connectorEntityServiceMock(),
);
jest.mock("../../services/connectorService", () =>
  require("../../test/AddSourceModalMockFactories").connectorServiceMock(),
);
jest.mock("../../services/dataSourceService", () => ({
  ...require("../../test/AddSourceModalMockFactories").dataSourceServiceMock(),
  createSnowflakeSource: jest.fn(),
  inferSnowflakeSource: jest.fn(),
  testConnection: jest.fn(),
}));

const createMock = jest.mocked(createSnowflakeSource);
const inferMock = jest.mocked(inferSnowflakeSource);
const testMock = jest.mocked(testConnection);
// Not a key: the form sends whatever text it holds and the server judges it.
const KEY_TEXT = "pasted-key-text";
const brand = (brandsOn as ConnectorBrand[]).find((b) => b.id === "snowflake") as ConnectorBrand;

function renderForm(name = "Orders") {
  const props = {
    brand,
    brands: [brand],
    name,
    formId: "snowflake-test-form",
    onSubmitStart: jest.fn(),
    onNameMissing: jest.fn(),
    onCreated: jest.fn(),
    onClose: jest.fn(),
  };
  renderWithStore(<SnowflakeForm {...props} />);
  return props;
}

const set = (label: string | RegExp, value: string) =>
  fireEvent.change(screen.getByLabelText(label), { target: { value } });

function fill() {
  set("Account identifier", " myorg-account123 ");
  set("User", " HELIO_SVC ");
  set("Private key", KEY_TEXT);
  set("Warehouse", " WH ");
  set("Role", " READER ");
  set("Query", "SELECT 1");
}

const press = (name: string | RegExp) => fireEvent.click(screen.getByRole("button", { name }));

beforeEach(() => jest.clearAllMocks());

describe("SnowflakeForm", () => {
  it("is the form of the snowflake brand, behind the snowflakeSource feature, with a generic icon", () => {
    expect(BRAND_FORMS.snowflake?.feature).toBe("snowflakeSource");
    expect(BRAND_FORMS.snowflake?.ownsFooter).toBe(true);
    expect(brand.icon.type).toBe("generic");
  });

  it("says next to the query what a read costs, and that a test starts no warehouse", () => {
    renderForm();
    const note = screen.getByText(/uses your credits/);
    expect(note).toHaveTextContent(
      "at least one minute each time the warehouse starts. That happens on every pipeline run, scheduled runs included, and when you, or someone who can edit a pipeline that uses this source, asks for a sample or preview of it. Opening or editing a pipeline does not read it. Create source and Infer schema can start the warehouse too. Testing the connection does not start a warehouse.",
    );
    expect(screen.getByLabelText("Query").getAttribute("aria-describedby")).toContain(note.id);
  });

  it("asks for a name before anything is sent", () => {
    const p = renderForm("");
    fill();
    press("Create source");
    expect(p.onNameMissing).toHaveBeenCalled();
    expect(createMock).not.toHaveBeenCalled();
  });

  it("names the first missing field and sends nothing", () => {
    renderForm();
    const cases: [string | RegExp, RegExp][] = [
      ["Account identifier", /account identifier/i],
      ["User", /user's name/i],
      ["Private key", /private key/i],
      ["Warehouse", /warehouse's name/i],
      ["Role", /role's name/i],
      ["Query", /query to read/i],
    ];
    for (const [label, message] of cases) {
      fill();
      set(label, "  ");
      press("Create source");
      expect(screen.getByRole("alert")).toHaveTextContent(message);
      press("Infer schema");
      expect(screen.getByRole("alert")).toHaveTextContent(message);
    }
    expect(createMock).not.toHaveBeenCalled();
    expect(inferMock).not.toHaveBeenCalled();
  });

  it("creates without inferring first, sending the trimmed names, the query as written and the key, then clears the key", async () => {
    createMock.mockResolvedValue({
      source: { id: "s1", name: "Orders" },
      fetchError: null,
    } as never);
    const p = renderForm();
    fill();
    set("Database (optional)", " DB ");
    set("Schema (optional)", "  ");
    set("Row cap (optional)", "500");
    press("Create source");
    await waitFor(() => expect(p.onCreated).toHaveBeenCalledWith("s1"));
    expect(createMock).toHaveBeenCalledWith("Orders", {
      account: "myorg-account123",
      user: "HELIO_SVC",
      warehouse: "WH",
      role: "READER",
      database: "DB",
      query: "SELECT 1",
      rowCap: 500,
      privateKey: KEY_TEXT,
    });
    expect(screen.getByLabelText("Private key")).toHaveValue("");
    expect(inferMock).not.toHaveBeenCalled();
  });

  it("refuses a row cap that is not a whole number from 1 to 25000 instead of dropping it", async () => {
    createMock.mockResolvedValue({
      source: { id: "s1", name: "Orders" },
      fetchError: null,
    } as never);
    const p = renderForm();
    fill();
    for (const typed of ["1.5", "-5", "0", "25001", "1e", "lots"]) {
      set("Row cap (optional)", typed);
      press("Create source");
      expect(screen.getByRole("alert")).toHaveTextContent("Enter a whole number from 1 to 25000");
      expect(screen.getByLabelText("Row cap (optional)")).toHaveValue(typed);
    }
    expect(createMock).not.toHaveBeenCalled();
    set("Row cap (optional)", " 25000 ");
    press("Create source");
    await waitFor(() => expect(p.onCreated).toHaveBeenCalled());
    expect(createMock.mock.calls[0][1].rowCap).toBe(25000);
  });

  it("reads the key from a chosen file and drops the file with the key", async () => {
    createMock.mockResolvedValue({
      source: { id: "s1", name: "Orders" },
      fetchError: null,
    } as never);
    const p = renderForm();
    fill();
    set("Private key", "");
    const input = screen.getByLabelText("Private key file") as HTMLInputElement;
    const file = new File(["from-file"], "rsa_key.p8");
    file.text = () => Promise.resolve("from-file");
    fireEvent.change(input, { target: { files: [file] } });
    await waitFor(() => expect(screen.getByLabelText("Private key")).toHaveValue("from-file"));
    press("Create source");
    await waitFor(() => expect(p.onCreated).toHaveBeenCalled());
    expect(createMock.mock.calls[0][1].privateKey).toBe("from-file");
    expect(input.value).toBe("");
  });

  it("turns autocomplete off for the key and never prefills it", () => {
    renderForm();
    expect(screen.getByLabelText("Private key")).toHaveAttribute("autocomplete", "off");
    expect(screen.getByLabelText("Private key")).toHaveValue("");
  });

  it("shows the server's refusal as an alert, moves focus to it, and clears the key", async () => {
    createMock.mockRejectedValue({
      isAxiosError: true,
      response: { data: { error: "The private key must be an RSA key" } },
    });
    renderForm();
    fill();
    press("Create source");
    const alert = await screen.findByRole("alert");
    expect(alert).toHaveTextContent("The private key must be an RSA key");
    await waitFor(() => expect(alert).toHaveFocus());
    expect(screen.getByLabelText("Private key")).toHaveValue("");
  });

  it("keeps the form open and shows the read failure when the source was created but not read", async () => {
    createMock.mockResolvedValue({
      source: { id: "s1", name: "Orders" },
      fetchError: "Snowflake sign-in failed: Snowflake refused the key pair",
    } as never);
    const p = renderForm();
    fill();
    press("Create source");
    expect(await screen.findByText(/sign-in failed/)).toBeInTheDocument();
    expect(p.onClose).not.toHaveBeenCalled();
    expect(screen.queryByRole("button", { name: "Create source" })).not.toBeInTheDocument();
  });

  it("infers the schema into a table and shows the server's error when it cannot", async () => {
    inferMock.mockResolvedValueOnce([
      { name: "ORDER_ID", displayName: "ORDER_ID", dataType: "integer", nullable: false },
    ]);
    renderForm();
    fill();
    press("Infer schema");
    expect(await screen.findByText("ORDER_ID")).toBeInTheDocument();
    expect(screen.getByLabelText("Private key")).toHaveValue(KEY_TEXT);

    inferMock.mockRejectedValueOnce({
      isAxiosError: true,
      response: { data: { error: "Snowflake refused the request (HTTP 422)" } },
    });
    press("Infer schema");
    expect(await screen.findByRole("alert")).toHaveTextContent("HTTP 422");
    expect(screen.queryByText("ORDER_ID")).not.toBeInTheDocument();
  });

  it("tests the connection with type snowflake, refusing first when a field is missing", async () => {
    testMock.mockResolvedValue({ ok: true, error: null });
    renderForm();
    press(/test connection/i);
    expect(testMock).not.toHaveBeenCalled();
    fill();
    press(/test connection/i);
    await waitFor(() => expect(testMock).toHaveBeenCalledTimes(1));
    expect(testMock.mock.calls[0][0]).toBe("snowflake");
    expect(testMock.mock.calls[0][1]).toMatchObject({ account: "myorg-account123" });
    expect(await screen.findByText(/connected/i)).toBeInTheDocument();
  });
});

describe("the Add source picker and the snowflakeSource flag", () => {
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
    ["false", { snowflakeSource: false }],
    ["missing", {}],
  ])("shows no tile when the flag is %s for the user", async (_label, features) => {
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
    expect(screen.queryByRole("radio", { name: "Snowflake" })).not.toBeInTheDocument();
  });

  it("shows the tile, and then the form, when the flag is on", async () => {
    renderWithStore(<AddSourceModal onClose={jest.fn()} />, {
      auth: {
        status: "authenticated",
        currentUser: sheetsOnUser({ features: { snowflakeSource: true } }),
      },
    });
    fireEvent.click(await screen.findByRole("radio", { name: "Snowflake" }));
    expect(await screen.findByLabelText("Account identifier")).toBeInTheDocument();
  });
});
