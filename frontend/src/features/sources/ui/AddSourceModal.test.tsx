import { fireEvent, screen, waitFor } from "@testing-library/react";
import {
  createImageSourceUpload as createImageSourceUploadRequest,
  createImageSourceUrl as createImageSourceUrlRequest,
  createTextSourceUpload as createTextSourceUploadRequest,
  createTextSourceUrl as createTextSourceUrlRequest,
  createPdfSourceUpload as createPdfSourceUploadRequest,
  createPdfSourceUrl as createPdfSourceUrlRequest,
} from "../services/dataSourceService";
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

const createTextSourceUploadMock = jest.mocked(createTextSourceUploadRequest);
const createTextSourceUrlMock = jest.mocked(createTextSourceUrlRequest);
const createPdfSourceUploadMock = jest.mocked(createPdfSourceUploadRequest);
const createPdfSourceUrlMock = jest.mocked(createPdfSourceUrlRequest);
const createImageSourceUploadMock = jest.mocked(createImageSourceUploadRequest);
const createImageSourceUrlMock = jest.mocked(createImageSourceUrlRequest);

describe("AddSourceModal — text/Markdown source (HEL-215)", () => {
  beforeEach(() => {
    jest.clearAllMocks();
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

  function openTextTab() {
    renderWithStore(<AddSourceModal onClose={jest.fn()} />);
    fireEvent.click(screen.getByRole("button", { name: /text\/markdown/i }));
  }

  it("shows the text source name field and ingestion-method toggle when selected", () => {
    openTextTab();
    expect(screen.getByLabelText("Source name")).toBeInTheDocument();
    expect(screen.getByRole("button", { name: /upload file/i })).toBeInTheDocument();
    expect(screen.getByRole("button", { name: /from url/i })).toBeInTheDocument();
  });

  it("creates a text source via upload and refreshes the sources list", async () => {
    createTextSourceUploadMock.mockResolvedValue({
      id: "ds-1",
      name: "Notes",
      type: "text",
      createdAt: "2026-01-01T00:00:00Z",
      updatedAt: "2026-01-01T00:00:00Z",
      inferredSchema: [],
      config: { path: "text/ds-1.txt" },
    });
    const onClose = jest.fn();
    const { store } = renderWithStore(<AddSourceModal onClose={onClose} />);
    fireEvent.click(screen.getByRole("button", { name: /text\/markdown/i }));

    fireEvent.change(screen.getByLabelText("Source name"), { target: { value: "Notes" } });
    const file = new File(["hello"], "notes.txt", { type: "text/plain" });
    fireEvent.change(screen.getByLabelText(/text\/markdown file/i), {
      target: { files: [file] },
    });
    fireEvent.click(screen.getByRole("button", { name: /create source/i }));

    await waitFor(() => expect(createTextSourceUploadMock).toHaveBeenCalledWith("Notes", file));
    await waitFor(() => expect(onClose).toHaveBeenCalled());
    // F-008: the new source is selected (not silently buried at the bottom
    // of the list) and exactly one confirmation toast is pushed.
    expect(store.getState().sources.selectedSourceId).toBe("ds-1");
    // HEL-535 5.11 — a direct-service create path (no thunk, no listener):
    // this toast can only come from finishCreate itself.
    expect(store.getState().toasts.items).toHaveLength(1);
    expect(store.getState().toasts.items[0]).toMatchObject({
      variant: "success",
      message: 'Data source "Notes" created.',
    });
  });

  it("creates a text source via URL ingestion", async () => {
    createTextSourceUrlMock.mockResolvedValue({
      id: "ds-2",
      name: "URL Notes",
      type: "text",
      createdAt: "2026-01-01T00:00:00Z",
      updatedAt: "2026-01-01T00:00:00Z",
      inferredSchema: [],
      config: { path: "text/ds-2.txt", sourceUrl: "https://example.com/notes.txt" },
    });
    const onClose = jest.fn();
    renderWithStore(<AddSourceModal onClose={onClose} />);
    fireEvent.click(screen.getByRole("button", { name: /text\/markdown/i }));

    fireEvent.change(screen.getByLabelText("Source name"), { target: { value: "URL Notes" } });
    fireEvent.click(screen.getByRole("button", { name: /from url/i }));
    fireEvent.change(screen.getByLabelText("URL"), {
      target: { value: "https://example.com/notes.txt" },
    });
    fireEvent.click(screen.getByRole("button", { name: /create source/i }));

    await waitFor(() =>
      expect(createTextSourceUrlMock).toHaveBeenCalledWith(
        "URL Notes",
        "https://example.com/notes.txt",
      ),
    );
    await waitFor(() => expect(onClose).toHaveBeenCalled());
  });

  it("shows an error and does not close when name is missing", async () => {
    const onClose = jest.fn();
    renderWithStore(<AddSourceModal onClose={onClose} />);
    fireEvent.click(screen.getByRole("button", { name: /text\/markdown/i }));

    const file = new File(["hello"], "notes.txt", { type: "text/plain" });
    fireEvent.change(screen.getByLabelText(/text\/markdown file/i), {
      target: { files: [file] },
    });
    fireEvent.click(screen.getByRole("button", { name: /create source/i }));

    // F-051: the shared <InlineError> default variant carries no alert role
    // (matches every other plain-text InlineError consumer app-wide); F-052
    // moves focus to the invalid field and marks it `aria-invalid` instead —
    // assert both.
    expect(await screen.findByText(/name is required/i)).toBeInTheDocument();
    const nameInput = screen.getByLabelText(/source name/i);
    expect(nameInput).toHaveAttribute("aria-invalid", "true");
    expect(nameInput).toHaveFocus();
    expect(createTextSourceUploadMock).not.toHaveBeenCalled();
    expect(onClose).not.toHaveBeenCalled();
  });
});

describe("AddSourceModal — PDF source (HEL-214)", () => {
  beforeEach(() => {
    jest.clearAllMocks();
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

  function openPdfTab() {
    renderWithStore(<AddSourceModal onClose={jest.fn()} />);
    fireEvent.click(screen.getByRole("button", { name: /^pdf$/i }));
  }

  it("shows the pdf source name field and ingestion-method toggle when selected", () => {
    openPdfTab();
    expect(screen.getByLabelText("Source name")).toBeInTheDocument();
    expect(screen.getByRole("button", { name: /upload file/i })).toBeInTheDocument();
    expect(screen.getByRole("button", { name: /from url/i })).toBeInTheDocument();
  });

  it("creates a pdf source via upload and refreshes the sources list", async () => {
    createPdfSourceUploadMock.mockResolvedValue({
      id: "ds-1",
      name: "Report",
      type: "pdf",
      createdAt: "2026-01-01T00:00:00Z",
      updatedAt: "2026-01-01T00:00:00Z",
      inferredSchema: [],
      config: { path: "pdf/ds-1.pdf" },
    });
    const onClose = jest.fn();
    renderWithStore(<AddSourceModal onClose={onClose} />);
    fireEvent.click(screen.getByRole("button", { name: /^pdf$/i }));

    fireEvent.change(screen.getByLabelText("Source name"), { target: { value: "Report" } });
    const file = new File(["%PDF-1.4"], "report.pdf", { type: "application/pdf" });
    fireEvent.change(screen.getByLabelText(/pdf file/i), {
      target: { files: [file] },
    });
    fireEvent.click(screen.getByRole("button", { name: /create source/i }));

    await waitFor(() => expect(createPdfSourceUploadMock).toHaveBeenCalledWith("Report", file));
    await waitFor(() => expect(onClose).toHaveBeenCalled());
  });

  it("creates a pdf source via URL ingestion", async () => {
    createPdfSourceUrlMock.mockResolvedValue({
      id: "ds-2",
      name: "URL Report",
      type: "pdf",
      createdAt: "2026-01-01T00:00:00Z",
      updatedAt: "2026-01-01T00:00:00Z",
      inferredSchema: [],
      config: { path: "pdf/ds-2.pdf", sourceUrl: "https://example.com/report.pdf" },
    });
    const onClose = jest.fn();
    renderWithStore(<AddSourceModal onClose={onClose} />);
    fireEvent.click(screen.getByRole("button", { name: /^pdf$/i }));

    fireEvent.change(screen.getByLabelText("Source name"), { target: { value: "URL Report" } });
    fireEvent.click(screen.getByRole("button", { name: /from url/i }));
    fireEvent.change(screen.getByLabelText("URL"), {
      target: { value: "https://example.com/report.pdf" },
    });
    fireEvent.click(screen.getByRole("button", { name: /create source/i }));

    await waitFor(() =>
      expect(createPdfSourceUrlMock).toHaveBeenCalledWith(
        "URL Report",
        "https://example.com/report.pdf",
      ),
    );
    await waitFor(() => expect(onClose).toHaveBeenCalled());
  });

  it("shows an error and does not close when name is missing", async () => {
    const onClose = jest.fn();
    renderWithStore(<AddSourceModal onClose={onClose} />);
    fireEvent.click(screen.getByRole("button", { name: /^pdf$/i }));

    const file = new File(["%PDF-1.4"], "report.pdf", { type: "application/pdf" });
    fireEvent.change(screen.getByLabelText(/pdf file/i), {
      target: { files: [file] },
    });
    fireEvent.click(screen.getByRole("button", { name: /create source/i }));

    // F-051: the shared <InlineError> default variant carries no alert role
    // (matches every other plain-text InlineError consumer app-wide); F-052
    // moves focus to the invalid field and marks it `aria-invalid` instead —
    // assert both.
    expect(await screen.findByText(/name is required/i)).toBeInTheDocument();
    const nameInput = screen.getByLabelText(/source name/i);
    expect(nameInput).toHaveAttribute("aria-invalid", "true");
    expect(nameInput).toHaveFocus();
    expect(createPdfSourceUploadMock).not.toHaveBeenCalled();
    expect(onClose).not.toHaveBeenCalled();
  });
});

describe("AddSourceModal — image source (HEL-216)", () => {
  beforeEach(() => {
    jest.clearAllMocks();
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

  function openImageTab() {
    renderWithStore(<AddSourceModal onClose={jest.fn()} />);
    fireEvent.click(screen.getByRole("button", { name: /^image$/i }));
  }

  it("shows the image source name field and ingestion-method toggle when selected", () => {
    openImageTab();
    expect(screen.getByLabelText("Source name")).toBeInTheDocument();
    expect(screen.getByRole("button", { name: /upload file/i })).toBeInTheDocument();
    expect(screen.getByRole("button", { name: /from url/i })).toBeInTheDocument();
  });

  it("creates an image source via upload and refreshes the sources list", async () => {
    createImageSourceUploadMock.mockResolvedValue({
      id: "ds-1",
      name: "Photo",
      type: "image",
      createdAt: "2026-01-01T00:00:00Z",
      updatedAt: "2026-01-01T00:00:00Z",
      inferredSchema: [],
      config: { path: "image/ds-1.png" },
    });
    const onClose = jest.fn();
    renderWithStore(<AddSourceModal onClose={onClose} />);
    fireEvent.click(screen.getByRole("button", { name: /^image$/i }));

    fireEvent.change(screen.getByLabelText("Source name"), { target: { value: "Photo" } });
    const file = new File(["fake-bytes"], "photo.png", { type: "image/png" });
    fireEvent.change(screen.getByLabelText(/image file/i), {
      target: { files: [file] },
    });
    fireEvent.click(screen.getByRole("button", { name: /create source/i }));

    await waitFor(() => expect(createImageSourceUploadMock).toHaveBeenCalledWith("Photo", file));
    await waitFor(() => expect(onClose).toHaveBeenCalled());
  });

  it("creates an image source via URL ingestion", async () => {
    createImageSourceUrlMock.mockResolvedValue({
      id: "ds-2",
      name: "URL Photo",
      type: "image",
      createdAt: "2026-01-01T00:00:00Z",
      updatedAt: "2026-01-01T00:00:00Z",
      inferredSchema: [],
      config: { path: "image/ds-2.png", sourceUrl: "https://example.com/photo.png" },
    });
    const onClose = jest.fn();
    renderWithStore(<AddSourceModal onClose={onClose} />);
    fireEvent.click(screen.getByRole("button", { name: /^image$/i }));

    fireEvent.change(screen.getByLabelText("Source name"), { target: { value: "URL Photo" } });
    fireEvent.click(screen.getByRole("button", { name: /from url/i }));
    fireEvent.change(screen.getByLabelText("URL"), {
      target: { value: "https://example.com/photo.png" },
    });
    fireEvent.click(screen.getByRole("button", { name: /create source/i }));

    await waitFor(() =>
      expect(createImageSourceUrlMock).toHaveBeenCalledWith(
        "URL Photo",
        "https://example.com/photo.png",
      ),
    );
    await waitFor(() => expect(onClose).toHaveBeenCalled());
  });

  it("shows an error and does not close when name is missing", async () => {
    const onClose = jest.fn();
    renderWithStore(<AddSourceModal onClose={onClose} />);
    fireEvent.click(screen.getByRole("button", { name: /^image$/i }));

    const file = new File(["fake-bytes"], "photo.png", { type: "image/png" });
    fireEvent.change(screen.getByLabelText(/image file/i), {
      target: { files: [file] },
    });
    fireEvent.click(screen.getByRole("button", { name: /create source/i }));

    // F-051: the shared <InlineError> default variant carries no alert role
    // (matches every other plain-text InlineError consumer app-wide); F-052
    // moves focus to the invalid field and marks it `aria-invalid` instead —
    // assert both.
    expect(await screen.findByText(/name is required/i)).toBeInTheDocument();
    const nameInput = screen.getByLabelText(/source name/i);
    expect(nameInput).toHaveAttribute("aria-invalid", "true");
    expect(nameInput).toHaveFocus();
    expect(createImageSourceUploadMock).not.toHaveBeenCalled();
    expect(onClose).not.toHaveBeenCalled();
  });
});
