import { fireEvent, screen, waitFor } from "@testing-library/react";
import {
  createCsvSource as createCsvSourceRequest,
  createRestSource as createRestSourceRequest,
  createStaticSource as createStaticSourceRequest,
  inferFromCsv as inferFromCsvRequest,
  inferFromJson as inferFromJsonRequest,
  testConnection as testConnectionRequest,
} from "../services/dataSourceService";
import { fetchConnectors as fetchConnectorsRequest } from "../../connectors/services/connectorEntityService";
import { renderWithStore } from "../../../test/renderWithStore";
import { AddSourceModal } from "./AddSourceModal";

// HEL-827: ConnectorSelectField fetches GET /api/connectors on mount
// (connectorsSlice's fetchConnectors thunk). Resolve with one Connector so
// the REST tests below can select it the way a real user would.
jest.mock("../../connectors/services/connectorEntityService", () =>
  require("../test/AddSourceModalMockFactories").connectorEntityServiceMock(),
);

// HEL-484: SourceTypeToggle fetches GET /api/connector-types on mount. Resolve
// with the same 7-kind/order/label set the pre-registry hardcoded toggle
// rendered, so every existing assertion here (which locates buttons by their
// pre-registry labels) keeps passing unchanged.
jest.mock("../services/connectorService", () =>
  require("../test/AddSourceModalMockFactories").connectorServiceMock(),
);

jest.mock("../services/dataSourceService", () =>
  require("../test/AddSourceModalMockFactories").dataSourceServiceMock(),
);
const createStaticSourceMock = jest.mocked(createStaticSourceRequest);
const createRestSourceMock = jest.mocked(createRestSourceRequest);
const createCsvSourceMock = jest.mocked(createCsvSourceRequest);
const inferFromCsvMock = jest.mocked(inferFromCsvRequest);
const inferFromJsonMock = jest.mocked(inferFromJsonRequest);
const testConnectionMock = jest.mocked(testConnectionRequest);
const fetchConnectorsMock = jest.mocked(fetchConnectorsRequest);

/** HEL-827: selects the mocked Connector via the picker — the REST form now
 *  requires this before endpoint/test/create are reachable. */
async function selectTestConnector() {
  fireEvent.click(screen.getByRole("combobox", { name: "Connector" }));
  const option = await screen.findByRole("option", { name: /test api/i });
  fireEvent.click(option);
  await waitFor(() => expect(screen.getByLabelText("Endpoint path")).toBeEnabled());
}

describe("AddSourceModal — REST API connection test (HEL-480)", () => {
  beforeEach(() => {
    jest.clearAllMocks();
    fetchConnectorsMock.mockResolvedValue([
      {
        id: "connector-1",
        ownerId: "user-1",
        name: "Test API",
        kind: "rest_api",
        baseUrl: "https://api.example.com",
        config: { authType: "none" },
        createdAt: "2026-01-01T00:00:00Z",
        updatedAt: "2026-01-01T00:00:00Z",
        dependentCount: 0,
        pending: false,
      },
    ]);
    // jsdom does not implement showModal/close natively (Modal.tsx uses a
    // native <dialog>); stub them, mirroring shared/ui/Modal.test.tsx.
    HTMLDialogElement.prototype.showModal = jest.fn(function (this: HTMLDialogElement) {
      this.setAttribute("open", "");
    });
    HTMLDialogElement.prototype.close = jest.fn(function (this: HTMLDialogElement) {
      this.removeAttribute("open");
      this.dispatchEvent(new Event("close"));
    });
  });

  // REST API is the modal's default source type, so RestApiForm — and its
  // new TestConnectionAffordance — render without any tab switch.

  it("renders a Connector picker and a 'Test connection' affordance alongside the endpoint/JSON path fields", () => {
    renderWithStore(<AddSourceModal onClose={jest.fn()} />);
    expect(screen.getByRole("combobox", { name: "Connector" })).toBeInTheDocument();
    expect(screen.getByLabelText("Endpoint path")).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Test connection" })).toBeInTheDocument();
  });

  // HEL-827: no Connector selected yet — save/test before this point must be
  // unreachable, proving the UI never emits a bare-url create/test request.
  it("disables 'Test connection' and the endpoint field until a Connector is selected", () => {
    renderWithStore(<AddSourceModal onClose={jest.fn()} />);
    expect(screen.getByLabelText("Endpoint path")).toBeDisabled();
    expect(screen.getByRole("button", { name: "Test connection" })).toBeDisabled();
  });

  // Design Decision 5a regression: TestConnectionAffordance's button MUST be
  // type="button" — AddSourceModal wraps RestApiForm in one native
  // <form onSubmit={handlePreview}> (configure step), so a submit-typed
  // button would fire handlePreview -> inferFromJson and silently advance
  // the modal to the preview step instead of just triggering the test.
  it("clicking 'Test connection' does not submit the configure form or advance past the configure step", async () => {
    testConnectionMock.mockResolvedValue({ ok: true, error: null });
    renderWithStore(<AddSourceModal onClose={jest.fn()} />);
    await selectTestConnector();

    fireEvent.change(screen.getByLabelText("Endpoint path"), {
      target: { value: "/v1/accounts" },
    });
    fireEvent.click(screen.getByRole("button", { name: "Test connection" }));

    await waitFor(() => expect(testConnectionMock).toHaveBeenCalled());

    expect(inferFromJsonMock).not.toHaveBeenCalled();
    // Still on the configure step: "Preview schema" (the configure-step
    // submit button) is present; "Create source" only exists once `step`
    // has advanced to "preview", so its absence proves it never did.
    expect(screen.getByRole("button", { name: /preview schema/i })).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: /create source/i })).not.toBeInTheDocument();
  });

  it("shows a success indicator after a successful test", async () => {
    testConnectionMock.mockResolvedValue({ ok: true, error: null });
    renderWithStore(<AddSourceModal onClose={jest.fn()} />);
    await selectTestConnector();

    fireEvent.change(screen.getByLabelText("Endpoint path"), {
      target: { value: "/v1/accounts" },
    });
    fireEvent.click(screen.getByRole("button", { name: "Test connection" }));

    await waitFor(() => {
      expect(screen.getByText(/Connected/)).toBeInTheDocument();
    });
  });

  // HEL-1025: the Add Source form shows the server's readable message through the same helper as the other two paths.
  it("shows the server's readable message inline after a failed test, and the shared line when the request throws", async () => {
    testConnectionMock.mockResolvedValueOnce({
      ok: false,
      error: "The server answered HTTP 404 (Not Found). Check the base URL and path.",
    });
    renderWithStore(<AddSourceModal onClose={jest.fn()} />);
    await selectTestConnector();

    fireEvent.change(screen.getByLabelText("Endpoint path"), {
      target: { value: "/v1/accounts" },
    });
    fireEvent.click(screen.getByRole("button", { name: "Test connection" }));
    expect(
      await screen.findByText(
        "The server answered HTTP 404 (Not Found). Check the base URL and path.",
      ),
    ).toBeInTheDocument();

    testConnectionMock.mockRejectedValueOnce(new Error("network down"));
    fireEvent.click(screen.getByRole("button", { name: "Test connection" }));
    expect(
      await screen.findByText("The connection test could not run. Try again."),
    ).toBeInTheDocument();
  });

  it("test request carries the selected connectorId and endpoint, never a bare url", async () => {
    testConnectionMock.mockResolvedValue({ ok: true, error: null });
    renderWithStore(<AddSourceModal onClose={jest.fn()} />);
    await selectTestConnector();

    fireEvent.change(screen.getByLabelText("Endpoint path"), {
      target: { value: "/v1/accounts" },
    });
    fireEvent.click(screen.getByRole("button", { name: "Test connection" }));

    await waitFor(() => expect(testConnectionMock).toHaveBeenCalled());
    const [, config] = testConnectionMock.mock.calls[0];
    expect(config).toMatchObject({ connectorId: "connector-1", endpoint: "/v1/accounts" });
    expect(config).not.toHaveProperty("url");
  });

  it("creates a REST source via the Connector + endpoint composed config", async () => {
    inferFromJsonMock.mockResolvedValue([]);
    createRestSourceMock.mockResolvedValue({
      source: {
        id: "ds-rest-1",
        name: "Sales API",
        type: "rest_api",
        createdAt: "2026-01-01T00:00:00Z",
        updatedAt: "2026-01-01T00:00:00Z",
        inferredSchema: [],
        config: { url: "https://api.example.com/v1/accounts" },
      },
      fetchError: null,
    });
    const onClose = jest.fn();
    renderWithStore(<AddSourceModal onClose={onClose} />);
    await selectTestConnector();

    fireEvent.change(screen.getByLabelText("Source name"), { target: { value: "Sales API" } });
    fireEvent.change(screen.getByLabelText("Endpoint path"), {
      target: { value: "/v1/accounts" },
    });
    fireEvent.click(screen.getByRole("button", { name: /preview schema/i }));

    await waitFor(() => expect(inferFromJsonMock).toHaveBeenCalled());
    const previewConfig = inferFromJsonMock.mock.calls[0][0];
    expect(previewConfig).toMatchObject({ connectorId: "connector-1", endpoint: "/v1/accounts" });
    expect(previewConfig).not.toHaveProperty("url");

    fireEvent.click(screen.getByRole("button", { name: /create source/i }));

    await waitFor(() => expect(createRestSourceMock).toHaveBeenCalled());
    const [, createConfig] = createRestSourceMock.mock.calls[0];
    expect(createConfig).toMatchObject({ connectorId: "connector-1", endpoint: "/v1/accounts" });
    expect(createConfig).not.toHaveProperty("url");
    await waitFor(() => expect(onClose).toHaveBeenCalled());
  });

  // design.md Decision 1 / spec scenario "User creates a Connector inline":
  // creating a Connector via the picker's "create new" flow selects the
  // returned Connector and preserves other REST field values already entered.
  it("creates a Connector inline via the picker and selects it without losing other field values", async () => {
    renderWithStore(<AddSourceModal onClose={jest.fn()} />);

    fireEvent.change(screen.getByLabelText("Source name"), { target: { value: "Sales API" } });

    fireEvent.click(screen.getByRole("combobox", { name: "Connector" }));
    fireEvent.click(await screen.findByRole("option", { name: /create new connector/i }));

    fireEvent.change(screen.getByLabelText("Name"), { target: { value: "New API" } });
    fireEvent.change(screen.getByLabelText("Base URL"), {
      target: { value: "https://new.example.com" },
    });
    fireEvent.click(screen.getByRole("button", { name: "Create connector" }));

    await waitFor(() =>
      expect(screen.queryByRole("button", { name: "Create connector" })).not.toBeInTheDocument(),
    );
    // The inner modal closed and the picker now shows the newly created
    // Connector selected — endpoint becomes reachable.
    await waitFor(() => expect(screen.getByLabelText("Endpoint path")).toBeEnabled());
    // The source name typed before opening the inner modal survived the
    // round trip (state lives in useRestSourceForm, unaffected by the child
    // modal mounting/unmounting).
    expect(screen.getByLabelText("Source name")).toHaveValue("Sales API");
  });
});

// F-008: the text-source-upload test above covers `finishCreate`'s direct
// (non-thunk) service-call shape, shared by text/pdf/image/REST/CSV. Static
// and SQL instead go through `dispatch(thunk(...)).unwrap()` — a distinct
// code path in `AddSourceModal.tsx` — so it gets its own coverage here.
// HEL-893 design D3/tasks.md 4.1/4.2: CSV columns always materialize as `String`, so the
// per-field data-type editor must be unreachable for CSV and every submitted override must be
// `string`, regardless of what the (now-`string`) inferred schema or any stale state carries.
describe("AddSourceModal — CSV source data-type lock (HEL-893)", () => {
  it("disables the data-type editor and shows the cast-step hint for a CSV source's preview fields", async () => {
    inferFromCsvMock.mockResolvedValue([
      { name: "id", displayName: "Id", dataType: "string", nullable: false },
      { name: "is_epic", displayName: "Is Epic", dataType: "string", nullable: false },
    ]);
    renderWithStore(<AddSourceModal onClose={jest.fn()} />);
    fireEvent.click(screen.getByRole("button", { name: /csv file/i }));

    fireEvent.change(screen.getByLabelText("Source name"), { target: { value: "Issues" } });
    const file = new File(["id,is_epic\n1,0\n"], "issues.csv", { type: "text/csv" });
    fireEvent.change(screen.getByLabelText("CSV file"), { target: { files: [file] } });
    fireEvent.click(screen.getByRole("button", { name: /preview schema/i }));

    await waitFor(() => expect(inferFromCsvMock).toHaveBeenCalled());
    expect(await screen.findByText(/CSV columns always load as string/i)).toBeInTheDocument();
    expect(screen.getByRole("combobox", { name: "Data type for id" })).toBeDisabled();
    expect(screen.getByRole("combobox", { name: "Data type for is_epic" })).toBeDisabled();
  });

  it("submits every CSV field override as string even if the fields already carry another value", async () => {
    inferFromCsvMock.mockResolvedValue([
      { name: "id", displayName: "Id", dataType: "string", nullable: false },
    ]);
    createCsvSourceMock.mockResolvedValue({
      id: "ds-csv-1",
      name: "Issues",
      type: "csv",
      createdAt: "2026-01-01T00:00:00Z",
      updatedAt: "2026-01-01T00:00:00Z",
      inferredSchema: [],
      config: { path: "csv/ds-csv-1.csv" },
    });
    const onClose = jest.fn();
    renderWithStore(<AddSourceModal onClose={onClose} />);
    fireEvent.click(screen.getByRole("button", { name: /csv file/i }));

    fireEvent.change(screen.getByLabelText("Source name"), { target: { value: "Issues" } });
    const file = new File(["id\n1\n"], "issues.csv", { type: "text/csv" });
    fireEvent.change(screen.getByLabelText("CSV file"), { target: { files: [file] } });
    fireEvent.click(screen.getByRole("button", { name: /preview schema/i }));

    await waitFor(() => expect(inferFromCsvMock).toHaveBeenCalled());
    fireEvent.click(await screen.findByRole("button", { name: /create source/i }));

    await waitFor(() => expect(createCsvSourceMock).toHaveBeenCalled());
    const [, , submittedFields] = createCsvSourceMock.mock.calls[0];
    expect(submittedFields).toEqual([
      { name: "id", displayName: "Id", dataType: "string", nullable: false },
    ]);
    await waitFor(() => expect(onClose).toHaveBeenCalled());
  });
});

describe("AddSourceModal — CSV size rejection (HEL-1221)", () => {
  it("shows the server's 413 message instead of the generic infer failure", async () => {
    inferFromCsvMock.mockRejectedValue({
      isAxiosError: true,
      response: { status: 413, data: { message: "CSV is too large: files are limited to 15 MiB" } },
    });
    renderWithStore(<AddSourceModal onClose={jest.fn()} />);
    fireEvent.click(screen.getByRole("button", { name: /csv file/i }));

    fireEvent.change(screen.getByLabelText("Source name"), { target: { value: "Issues" } });
    const file = new File(["id\n1\n"], "issues.csv", { type: "text/csv" });
    fireEvent.change(screen.getByLabelText("CSV file"), { target: { files: [file] } });
    fireEvent.click(screen.getByRole("button", { name: /preview schema/i }));

    expect(await screen.findByText(/files are limited to 15 MiB/)).toBeInTheDocument();
    expect(screen.queryByText(/Failed to infer schema/)).not.toBeInTheDocument();
  });
});

describe("AddSourceModal — static source (thunk-dispatched create path, F-008)", () => {
  beforeEach(() => {
    jest.clearAllMocks();
    HTMLDialogElement.prototype.showModal = jest.fn(function (this: HTMLDialogElement) {
      this.setAttribute("open", "");
    });
    HTMLDialogElement.prototype.close = jest.fn(function (this: HTMLDialogElement) {
      this.removeAttribute("open");
      this.dispatchEvent(new Event("close"));
    });
  });

  // HEL-535 D6/5.11 — `renderWithStore`'s plain store (used everywhere else
  // in this file) doesn't wire `listenerMiddleware`, so it can't observe the
  // toastListeners.ts `.fulfilled` entry this thunk path relies on for its
  // ONE toast (finishCreate passes `{ toast: false }` here — see
  // AddSourceModal.tsx). `withToastListeners: true` wires it in, mirroring
  // the real app store, so this test can assert exactly one toast — proving
  // the create path doesn't double-toast (finishCreate's own push plus the
  // listener's) the way it used to.
  it("selects the newly created source (not silently buried) and toasts exactly once, matching the direct-service path's wording", async () => {
    createStaticSourceMock.mockResolvedValue({
      id: "ds-static-1",
      name: "Ref table",
      type: "dataset",
      createdAt: "2026-01-01T00:00:00Z",
      updatedAt: "2026-01-01T00:00:00Z",
      inferredSchema: [],
    });
    const onClose = jest.fn();
    const { store } = renderWithStore(<AddSourceModal onClose={onClose} />, undefined, "/", {
      withToastListeners: true,
    });
    fireEvent.click(screen.getByRole("button", { name: /manual/i }));

    fireEvent.change(screen.getByLabelText("Source name"), { target: { value: "Ref table" } });
    fireEvent.change(screen.getByLabelText(/field 1 name/i), { target: { value: "id" } });
    fireEvent.click(screen.getByRole("button", { name: /next: add rows/i }));
    fireEvent.click(screen.getByRole("button", { name: /create source/i }));

    await waitFor(() =>
      expect(createStaticSourceMock).toHaveBeenCalledWith(
        "Ref table",
        [{ name: "id", type: "string", required: false }],
        [],
      ),
    );
    await waitFor(() => expect(onClose).toHaveBeenCalled());
    expect(store.getState().sources.selectedSourceId).toBe("ds-static-1");
    await waitFor(() => expect(store.getState().toasts.items).toHaveLength(1));
    // Same wording template as the direct-service path's toast above
    // (`Data source "<name>" created.`) — one action, one wording,
    // regardless of which of the modal's seven internal paths ran it.
    expect(store.getState().toasts.items[0]).toMatchObject({
      variant: "success",
      message: 'Data source "Ref table" created.',
    });
  });
});
