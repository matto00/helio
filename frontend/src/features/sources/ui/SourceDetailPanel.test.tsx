import { act, fireEvent, screen, waitFor } from "@testing-library/react";

import { fetchConnectors } from "../../connectors/services/connectorEntityService";
import {
  fetchCsvPreview as fetchCsvPreviewRequest,
  refreshSource as refreshSourceRequest,
  deleteSource as deleteSourceRequest,
  updateSource as updateSourceRequest,
} from "../services/dataSourceService";
import { renderWithStore } from "../../../test/renderWithStore";
import { SourceDetailPanel } from "./SourceDetailPanel";
import type { DataSource } from "../types/dataSource";

jest.mock("../services/dataSourceService", () => ({
  fetchCsvPreview: jest.fn(),
  fetchRestPreview: jest.fn(),
  refreshSource: jest.fn(),
  deleteSource: jest.fn(),
  updateSource: jest.fn(),
}));
jest.mock("../../connectors/services/connectorEntityService", () => ({
  fetchConnectors: jest.fn().mockResolvedValue([]),
}));

const refreshSourceMock = jest.mocked(refreshSourceRequest);
const fetchCsvPreviewMock = jest.mocked(fetchCsvPreviewRequest);
const deleteSourceMock = jest.mocked(deleteSourceRequest);
const updateSourceMock = jest.mocked(updateSourceRequest);

const csvSourceNoSchema: DataSource = {
  id: "src-1",
  name: "Sales CSV",
  type: "csv",
  createdAt: "2026-05-01T00:00:00Z",
  updatedAt: "2026-05-01T00:00:00Z",
  config: { path: "csv/src-1.csv" },
  inferredSchema: [],
};

const csvSource: DataSource = {
  ...csvSourceNoSchema,
  inferredSchema: [
    { name: "id", displayName: "ID", dataType: "integer", nullable: false },
    { name: "amount", displayName: "Amount", dataType: "float", nullable: true },
  ],
};

// HEL-539 (D5a) — `sql` is one of the 4 DataSourceKind values whose preview
// is not implemented; selecting it hits the deterministic
// previewUnsupported branch, never the real fetch/catch branch.
const sqlSource: DataSource = {
  id: "src-2",
  name: "Warehouse DB",
  type: "sql",
  createdAt: "2026-05-01T00:00:00Z",
  updatedAt: "2026-05-01T00:00:00Z",
  config: {
    dialect: "postgresql",
    host: "localhost",
    port: 5432,
    database: "warehouse",
    user: "reader",
    password: "secret",
    query: "select 1",
  },
  inferredSchema: [],
};

// HEL-564: a stored gcs source arrives redacted: the key's email and `hasServiceAccountKey`, never a key field.
const gcsSource: DataSource = {
  id: "src-3",
  name: "Orders bucket",
  type: "gcs",
  createdAt: "2026-05-01T00:00:00Z",
  updatedAt: "2026-05-01T00:00:00Z",
  config: {
    bucket: "my-bucket",
    objectKey: "data/orders.csv",
    clientEmail: "sa@my-project.iam.gserviceaccount.com",
    hasServiceAccountKey: true,
  },
  inferredSchema: [],
};

// HEL-568: a stored s3 source arrives redacted: `hasAccessKey`, never the key id or the secret.
const s3Source: DataSource = {
  id: "src-4",
  name: "Orders S3",
  type: "s3",
  createdAt: "2026-05-01T00:00:00Z",
  updatedAt: "2026-05-01T00:00:00Z",
  config: {
    bucket: "my-bucket",
    objectKey: "data/orders.csv",
    region: "eu-west-1",
    hasAccessKey: true,
  },
  inferredSchema: [],
};

const restSource = {
  ...csvSourceNoSchema,
  id: "src-5",
  name: "Orders API",
  type: "rest_api",
  config: { connectorId: "conn-1", endpoint: "/orders", method: "GET" },
} as unknown as DataSource;

describe("SourceDetailPanel", () => {
  // The panel's keyed siblings must not share a key: React then keeps copies of the form that no click closes.
  it("shows one Edit settings form for a REST source, and none once it is closed", async () => {
    renderWithStore(<SourceDetailPanel source={restSource} />);
    // The Connector list the page asks for has answered, so every part of the page has rendered again.
    await act(async () => {
      await Promise.allSettled(jest.mocked(fetchConnectors).mock.results.map((r) => r.value));
    });
    const toggle = () => fireEvent.click(screen.getByRole("button", { name: "Edit settings" }));
    const forms = () => screen.queryAllByRole("region", { name: "Edit settings" });

    toggle();
    expect(forms()).toHaveLength(1);
    toggle();
    expect(forms()).toHaveLength(0);
    toggle();
    expect(forms()).toHaveLength(1);
  });

  it("renders a redacted s3 source with its location and region, and no key material", () => {
    const { container } = renderWithStore(<SourceDetailPanel source={s3Source} />);
    expect(screen.getByText("Amazon S3")).toBeInTheDocument();
    expect(screen.getByText("s3://my-bucket/data/orders.csv · eu-west-1")).toBeInTheDocument();
    expect(container.textContent).not.toMatch(/secretAccessKey|accessKeyId|AKIA/i);
  });

  it("shows an s3 source's custom endpoint", () => {
    const source = {
      ...s3Source,
      config: { ...s3Source.config, endpoint: "https://minio.example.com" },
    } as DataSource;
    renderWithStore(<SourceDetailPanel source={source} />);
    expect(
      screen.getByText("s3://my-bucket/data/orders.csv · eu-west-1 · https://minio.example.com"),
    ).toBeInTheDocument();
  });

  it("renders a redacted gcs source with its location and the key's email, and no key material", () => {
    const { container } = renderWithStore(<SourceDetailPanel source={gcsSource} />);
    expect(screen.getByText("Cloud Storage")).toBeInTheDocument();
    expect(
      screen.getByText(
        "gs://my-bucket/data/orders.csv · Service account: sa@my-project.iam.gserviceaccount.com",
      ),
    ).toBeInTheDocument();
    expect(container.textContent).not.toMatch(/private_key|serviceAccountKey|BEGIN PRIVATE/i);
  });

  beforeEach(() => {
    refreshSourceMock.mockReset();
    deleteSourceMock.mockReset();
    deleteSourceMock.mockResolvedValue(undefined);
    updateSourceMock.mockReset();
  });

  it("renders the schema table when the source has an inferred schema", () => {
    renderWithStore(<SourceDetailPanel source={csvSource} />);
    expect(screen.getByRole("region", { name: /inferred schema/i })).toBeInTheDocument();
    expect(screen.getByText("id")).toBeInTheDocument();
    expect(screen.getByText("amount")).toBeInTheDocument();
  });

  it("renders its preview DataGrid at condensed density (preview variant default)", async () => {
    fetchCsvPreviewMock.mockResolvedValue({ headers: ["id"], rows: [["1"]] });
    const { container } = renderWithStore(<SourceDetailPanel source={csvSource} />);

    fireEvent.click(screen.getByRole("button", { name: /preview/i }));

    await waitFor(() => expect(screen.getByText("1")).toBeInTheDocument());

    expect(container.querySelector(".ui-data-grid")).toHaveClass("ui-data-grid--condensed");
  });

  describe("preview skeleton (HEL-528)", () => {
    it("shows a shape-matched preview skeleton on the initial load, not the 'Click Preview' hint", () => {
      fetchCsvPreviewMock.mockReturnValue(new Promise(() => {})); // never resolves
      const { container } = renderWithStore(<SourceDetailPanel source={csvSource} />);

      fireEvent.click(screen.getByRole("button", { name: /preview/i }));

      expect(container.querySelector(".ui-data-grid--preview")).toBeInTheDocument();
      expect(container.querySelector(".ui-skeleton")).toBeInTheDocument();
      expect(screen.queryByText(/click preview to load a sample/i)).not.toBeInTheDocument();
    });

    it("keeps the resolved DataGrid rendered during a Reload — does not replace it with the skeleton", async () => {
      fetchCsvPreviewMock.mockResolvedValueOnce({ headers: ["id"], rows: [["1"]] });
      const { container } = renderWithStore(<SourceDetailPanel source={csvSource} />);

      fireEvent.click(screen.getByRole("button", { name: /preview/i }));
      await waitFor(() => expect(screen.getByText("1")).toBeInTheDocument());

      // Reload — never resolves, so isLoading stays true with rows already populated.
      fetchCsvPreviewMock.mockReturnValueOnce(new Promise(() => {}));
      fireEvent.click(screen.getByRole("button", { name: /reload/i }));

      expect(screen.getByText("1")).toBeInTheDocument();
      expect(container.querySelectorAll(".ui-skeleton").length).toBe(0);
    });
  });

  it("renders the empty-schema affordance when the source has no inferred schema", () => {
    renderWithStore(<SourceDetailPanel source={csvSourceNoSchema} />);
    expect(screen.getByRole("region", { name: /schema not available/i })).toBeInTheDocument();
    expect(screen.getByRole("button", { name: /refresh source/i })).toBeInTheDocument();
    expect(screen.getByRole("button", { name: /delete and re-upload/i })).toBeInTheDocument();
  });

  it("calls refreshSource and re-fetches sources when Refresh source is clicked", async () => {
    refreshSourceMock.mockResolvedValue(csvSource);
    renderWithStore(<SourceDetailPanel source={csvSourceNoSchema} />);

    fireEvent.click(screen.getByRole("button", { name: /refresh source/i }));

    await waitFor(() => {
      expect(refreshSourceMock).toHaveBeenCalledWith("src-1", "csv");
    });
  });

  it("shows the backend's actionable error message when refresh fails with an axios 400", async () => {
    const axiosError = Object.assign(new Error("Request failed with status code 400"), {
      isAxiosError: true,
      response: {
        status: 400,
        data: { message: "Source file is missing on disk — delete the source and re-upload." },
      },
    });
    refreshSourceMock.mockRejectedValue(axiosError);
    renderWithStore(<SourceDetailPanel source={csvSourceNoSchema} />);

    fireEvent.click(screen.getByRole("button", { name: /refresh source/i }));

    expect(await screen.findByRole("alert")).toHaveTextContent(/missing on disk.*re-upload/i);
  });

  it("falls back to a generic message when the error is not an axios error", async () => {
    refreshSourceMock.mockRejectedValue(new Error("network down"));
    renderWithStore(<SourceDetailPanel source={csvSourceNoSchema} />);

    fireEvent.click(screen.getByRole("button", { name: /refresh source/i }));

    expect(await screen.findByRole("alert")).toHaveTextContent(/failed to refresh source/i);
  });

  it("F-179: the truncated source name carries a title attribute with the full name", () => {
    renderWithStore(<SourceDetailPanel source={csvSource} />);
    expect(screen.getByText("Sales CSV")).toHaveAttribute("title", "Sales CSV");
  });

  describe("delete confirmation (F-012)", () => {
    it("requires confirmation before deleting — no single-click delete", () => {
      renderWithStore(<SourceDetailPanel source={csvSourceNoSchema} />);

      fireEvent.click(screen.getByRole("button", { name: /delete and re-upload/i }));

      expect(deleteSourceMock).not.toHaveBeenCalled();
      expect(screen.getByRole("button", { name: /confirm delete/i })).toBeInTheDocument();

      fireEvent.click(screen.getByRole("button", { name: /confirm delete/i }));
      expect(deleteSourceMock).toHaveBeenCalledWith("src-1");
    });

    it("Cancel backs out without deleting", () => {
      renderWithStore(<SourceDetailPanel source={csvSourceNoSchema} />);

      fireEvent.click(screen.getByRole("button", { name: /delete and re-upload/i }));
      fireEvent.click(screen.getByRole("button", { name: /cancel delete/i }));

      expect(deleteSourceMock).not.toHaveBeenCalled();
      expect(screen.getByRole("button", { name: /delete and re-upload/i })).toBeInTheDocument();
    });
  });

  describe("inline rename (F-070)", () => {
    it("commits a rename via updateSource on Enter", async () => {
      updateSourceMock.mockResolvedValue({ ...csvSource, name: "Renamed Sales CSV" });
      renderWithStore(<SourceDetailPanel source={csvSource} />);

      fireEvent.click(screen.getByRole("button", { name: /rename sales csv/i }));
      const input = screen.getByRole("textbox", { name: /rename sales csv/i });
      fireEvent.change(input, { target: { value: "Renamed Sales CSV" } });
      fireEvent.keyDown(input, { key: "Enter" });

      await waitFor(() =>
        expect(updateSourceMock).toHaveBeenCalledWith("src-1", "Renamed Sales CSV"),
      );
    });

    it("Escape cancels without saving", () => {
      renderWithStore(<SourceDetailPanel source={csvSource} />);

      fireEvent.click(screen.getByRole("button", { name: /rename sales csv/i }));
      const input = screen.getByRole("textbox", { name: /rename sales csv/i });
      fireEvent.change(input, { target: { value: "Something else" } });
      fireEvent.keyDown(input, { key: "Escape" });

      expect(updateSourceMock).not.toHaveBeenCalled();
      expect(screen.getByText("Sales CSV")).toBeInTheDocument();
    });
  });

  // HEL-539 (D5a/task 2.7/4.3) — the prod-reachable retry-spam defect: a
  // deterministic capability limitation must never carry a Retry action,
  // while a real fetch failure on a preview-capable kind still does.
  describe("preview error/unsupported split (D5a)", () => {
    it("selecting an unsupported-preview source (sql) and clicking Preview renders the capability message with no Retry action", async () => {
      fetchCsvPreviewMock.mockClear();
      renderWithStore(<SourceDetailPanel source={sqlSource} />);

      fireEvent.click(screen.getByRole("button", { name: /preview/i }));

      const alert = await screen.findByRole("alert");
      expect(alert).toHaveTextContent("Preview is not supported for SQL sources.");
      expect(screen.queryByRole("button", { name: /retry/i })).not.toBeInTheDocument();
      // The fetch-based mocks were never invoked — this is a deterministic
      // branch, not a caught error.
      expect(fetchCsvPreviewMock).not.toHaveBeenCalled();
    });

    it("a real fetch failure on a preview-capable source (csv) renders previewError with a working Retry", async () => {
      fetchCsvPreviewMock.mockReset();
      fetchCsvPreviewMock.mockRejectedValueOnce(new Error("network down"));
      renderWithStore(<SourceDetailPanel source={csvSource} />);

      fireEvent.click(screen.getByRole("button", { name: /preview/i }));

      const alert = await screen.findByRole("alert");
      expect(alert).toHaveTextContent(/failed to fetch preview/i);
      const retryBtn = screen.getByRole("button", { name: "Retry" });

      fetchCsvPreviewMock.mockResolvedValueOnce({ headers: ["id"], rows: [["1"]] });
      fireEvent.click(retryBtn);

      await waitFor(() => expect(screen.getByText("1")).toBeInTheDocument());
      expect(screen.queryByRole("alert")).not.toBeInTheDocument();
      expect(fetchCsvPreviewMock).toHaveBeenCalledTimes(2);
    });
  });
});
