import { fireEvent, screen, waitFor } from "@testing-library/react";
import { uploadPanelImage as uploadPanelImageRequest } from "../../services/panelService";
import { renderWithStore } from "../../../../test/renderWithStore";
import { makeImagePanel } from "../../../../test/panelFixtures";
import { PanelDetailModal } from "./PanelDetailModal";
import { ownDashboardsInThisFile } from "../../../../test/seedOwnedDashboard";
import { panelBaseFields } from "../../test/PanelDetailModalHelpers";

// HEL-1780 D1 planned fixture migration: the panels rendered here belong to dashboards the caller owns.
ownDashboardsInThisFile("d1", "dashboard-1");

jest.mock("../../services/panelService", () => ({
  fetchPanels: jest.fn(),
  createPanel: jest.fn(),
  updatePanelAppearance: jest.fn(),
  updatePanelImage: jest.fn(),
  uploadPanelImage: jest.fn(),
  updatePanelDivider: jest.fn(),
  updatePanelForm: jest.fn(),
  updatePanelOutputControls: jest.fn(),
  updatePanelTextContent: jest.fn(),
  updatePanelMarkdownContent: jest.fn(),
}));

jest.mock("../../../pipelines/services/outputService", () => ({
  getOutputById: jest.fn(),
  getOutputRows: jest.fn().mockResolvedValue({ items: [], total: 0, offset: 0, limit: 200 }),
  listOutputPanels: jest.fn().mockResolvedValue([]),
  getFilterCapabilities: jest.fn().mockResolvedValue({ columns: [] }),
}));

jest.mock("../../../sources/services/dataSourceService", () => ({
  fetchDatasetSchema: jest.fn(),
}));

const uploadImageMock = jest.mocked(uploadPanelImageRequest);

const imageTestPanel = makeImagePanel({
  ...panelBaseFields,
  config: { imageUrl: "https://example.com/img.png", imageFit: "contain" },
});

function setupDialog() {
  HTMLDialogElement.prototype.showModal = jest.fn(function () {
    this.setAttribute("open", "");
  });
  HTMLDialogElement.prototype.close = jest.fn(function () {
    this.removeAttribute("open");
  });
}

function renderImageModal(onClose = jest.fn()) {
  setupDialog();
  return renderWithStore(<PanelDetailModal panel={imageTestPanel} onClose={onClose} />);
}

describe("Image editor upload (HEL-246)", () => {
  beforeEach(() => {
    uploadImageMock.mockReset();
  });

  it("uploads a selected file and sets the URL field to the returned url", async () => {
    uploadImageMock.mockResolvedValue({ id: "abc123", url: "/api/uploads/image/abc123" });
    renderImageModal();
    fireEvent.click(screen.getByRole("button", { name: "Edit panel" }));

    const file = new File(["fake-bytes"], "photo.png", { type: "image/png" });
    fireEvent.change(screen.getByLabelText("Upload image file"), { target: { files: [file] } });

    await waitFor(() => expect(uploadImageMock).toHaveBeenCalledWith(file));
    await waitFor(() =>
      expect(screen.getByLabelText("Image URL")).toHaveValue("/api/uploads/image/abc123"),
    );
  });

  it("shows an inline error and preserves the existing imageUrl when the upload fails", async () => {
    uploadImageMock.mockRejectedValue(new Error("boom"));
    renderImageModal();
    fireEvent.click(screen.getByRole("button", { name: "Edit panel" }));

    const file = new File(["fake-bytes"], "photo.png", { type: "image/png" });
    fireEvent.change(screen.getByLabelText("Upload image file"), { target: { files: [file] } });

    await waitFor(() => expect(screen.getByText(/Upload failed/)).toBeInTheDocument());
    expect(screen.getByLabelText("Image URL")).toHaveValue("https://example.com/img.png");
  });
});
