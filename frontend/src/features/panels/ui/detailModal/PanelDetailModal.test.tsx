import { fireEvent, screen, waitFor } from "@testing-library/react";
import { updatePanelAppearance as updatePanelAppearanceRequest } from "../../services/panelService";
import { updatePanelDivider as updatePanelDividerRequest } from "../../services/panelService";
import { updatePanelForm as updatePanelFormRequest } from "../../services/panelService";
import { uploadPanelImage as uploadPanelImageRequest } from "../../services/panelService";
import { getOutputById as getOutputByIdRequest } from "../../../pipelines/services/outputService";
import { fetchDatasetSchema as fetchDatasetSchemaRequest } from "../../../sources/services/dataSourceService";
import { renderWithStore } from "../../../../test/renderWithStore";
import type { Output } from "../../../pipelines/types/output";
import { PanelDetailModal } from "./PanelDetailModal";
import { ownDashboardsInThisFile } from "../../../../test/seedOwnedDashboard";
import { testPanel, dividerTestPanel } from "../../test/PanelDetailModalHelpers";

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

const updateAppearanceMock = jest.mocked(updatePanelAppearanceRequest);

const updateDividerMock = jest.mocked(updatePanelDividerRequest);

const updateFormMock = jest.mocked(updatePanelFormRequest);

const uploadImageMock = jest.mocked(uploadPanelImageRequest);

const getOutputByIdMock = jest.mocked(getOutputByIdRequest);

const fetchDatasetSchemaMock = jest.mocked(fetchDatasetSchemaRequest);

const testOutput: Output = {
  id: "output-1",
  pipelineId: "pipe-1",
  ownerId: "u1",
  name: "Revenue Table",
  kind: "table",
  config: {},
  schema: [],
  createdAt: "2026-01-01T00:00:00Z",
  updatedAt: "2026-01-01T00:00:00Z",
};

function setupDialog() {
  HTMLDialogElement.prototype.showModal = jest.fn(function () {
    this.setAttribute("open", "");
  });
  HTMLDialogElement.prototype.close = jest.fn(function () {
    this.removeAttribute("open");
  });
}

function renderModal(onClose = jest.fn()) {
  setupDialog();
  return renderWithStore(<PanelDetailModal panel={testPanel} onClose={onClose} />);
}

function renderDividerModal(onClose = jest.fn()) {
  setupDialog();
  return renderWithStore(<PanelDetailModal panel={dividerTestPanel} onClose={onClose} />);
}

describe("PanelDetailModal", () => {
  beforeEach(() => {
    updateAppearanceMock.mockReset();
    updateDividerMock.mockReset();
    updateFormMock.mockReset();
    uploadImageMock.mockReset();
    getOutputByIdMock.mockReset();
    getOutputByIdMock.mockResolvedValue(testOutput);
    fetchDatasetSchemaMock.mockReset();
    fetchDatasetSchemaMock.mockResolvedValue({
      fields: [
        { name: "quantity", type: "integer", required: true },
        { name: "note", type: "string", required: false },
      ],
    });
  });

  it("shows the panel title in the header", () => {
    renderModal();
    expect(screen.getByText(/Revenue/)).toBeInTheDocument();
  });

  it("opens the dialog via showModal on mount", () => {
    renderModal();
    expect(HTMLDialogElement.prototype.showModal).toHaveBeenCalled();
  });

  it("opens in view mode by default — Edit button visible, no tab bar", () => {
    renderModal();
    expect(screen.getByRole("button", { name: "Edit panel" })).toBeInTheDocument();
    expect(screen.queryByRole("tab", { name: "Appearance" })).not.toBeInTheDocument();
    expect(screen.queryByRole("tablist")).not.toBeInTheDocument();
  });

  // F-123 — "Customize" in the panel actions menu passes initialMode="edit"
  // so it opens straight into the settings form, instead of landing on the
  // same read-only view a plain card click opens.
  it("opens directly in edit mode when initialMode is 'edit'", () => {
    renderWithStore(<PanelDetailModal panel={testPanel} onClose={jest.fn()} initialMode="edit" />);
    expect(screen.getByRole("heading", { name: "Appearance" })).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "Edit panel" })).not.toBeInTheDocument();
  });

  // 2.1 — Edit mode shows unified form with no tab bar
  it("clicking Edit transitions to edit mode with a unified form — no tab bar present", () => {
    renderModal();
    fireEvent.click(screen.getByRole("button", { name: "Edit panel" }));
    expect(screen.queryByRole("tablist")).not.toBeInTheDocument();
    expect(screen.queryByRole("tab")).not.toBeInTheDocument();
    expect(screen.getByRole("heading", { name: "Appearance" })).toBeInTheDocument();
    expect(screen.getByLabelText("Revenue background color")).toBeInTheDocument();
  });

  // Output-kind sheet contract (specs/panel-detail-modal ADDED requirement) —
  // no field-mapping/aggregation control anywhere, and an Output link/Swap
  // output/placements note instead of a "Data" tab.
  it("output panel edit mode shows Output link/Swap output/placements note and no field-mapping control", async () => {
    renderModal();
    fireEvent.click(screen.getByRole("button", { name: "Edit panel" }));

    expect(await screen.findByRole("link", { name: "Revenue Table" })).toHaveAttribute(
      "href",
      "/pipelines/pipe-1?outputId=output-1",
    );
    expect(screen.getByRole("button", { name: "Swap output" })).toBeInTheDocument();
    expect(screen.getByText(/Used on/)).toBeInTheDocument();

    expect(screen.queryByRole("heading", { name: "Data" })).not.toBeInTheDocument();
    expect(screen.queryByLabelText("Value field")).not.toBeInTheDocument();
    expect(screen.queryByLabelText("Search data types")).not.toBeInTheDocument();
    expect(screen.queryByLabelText(/aggregation/i)).not.toBeInTheDocument();
  });

  // 2.1 — Divider panels show Appearance and Divider sections
  it("divider panel edit mode shows Appearance and Divider sections without a tab bar", () => {
    renderDividerModal();
    fireEvent.click(screen.getByRole("button", { name: "Edit panel" }));
    expect(screen.getByRole("heading", { name: "Appearance" })).toBeInTheDocument();
    expect(screen.getByRole("heading", { name: "Divider" })).toBeInTheDocument();
    expect(screen.queryByRole("tablist")).not.toBeInTheDocument();
    expect(screen.queryByRole("heading", { name: "Data" })).not.toBeInTheDocument();
  });

  it("close from view mode is immediate — no discard warning shown", () => {
    const onClose = jest.fn();
    renderModal(onClose);
    fireEvent.click(screen.getByRole("button", { name: "Close" }));
    expect(onClose).toHaveBeenCalled();
    expect(screen.queryByText("You have unsaved changes. Discard them?")).not.toBeInTheDocument();
  });

  it("close from edit mode with unsaved changes still shows discard warning", () => {
    renderModal();
    fireEvent.click(screen.getByRole("button", { name: "Edit panel" }));
    fireEvent.change(screen.getByLabelText("Revenue transparency"), {
      target: { value: "50" },
    });
    fireEvent.click(screen.getByRole("button", { name: "Close" }));
    expect(screen.getByText("You have unsaved changes. Discard them?")).toBeInTheDocument();
  });

  it("pressing E in view mode transitions to edit mode", () => {
    renderModal();
    const dialog = screen.getByRole("dialog", { name: "Revenue settings" });
    fireEvent.keyDown(dialog, { key: "e" });
    expect(screen.getByRole("heading", { name: "Appearance" })).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "Edit panel" })).not.toBeInTheDocument();
    expect(screen.queryByRole("tablist")).not.toBeInTheDocument();
  });

  it("pressing E when focus is on an input element inside the modal does not change mode", () => {
    renderModal();
    const dialog = screen.getByRole("dialog", { name: "Revenue settings" });

    const input = document.createElement("input");
    input.type = "text";
    dialog.appendChild(input);

    fireEvent.keyDown(input, { key: "e" });

    expect(screen.getByRole("button", { name: "Edit panel" })).toBeInTheDocument();
    expect(screen.queryByRole("tablist")).not.toBeInTheDocument();
  });

  // ✕ button — close behavior from edit mode. HEL-716: the ✕ button now
  // routes through the same unified `onClose` as backdrop-click/Escape/the
  // footer Cancel button (see openspec design.md Decision 5) — leaving edit
  // mode via any of those vectors always reverts to view mode rather than
  // closing the whole modal (only a dismiss from view mode actually closes).
  it("✕ button in edit mode with no changes returns to view mode (does not close)", () => {
    const onClose = jest.fn();
    renderModal(onClose);
    fireEvent.click(screen.getByRole("button", { name: "Edit panel" }));
    fireEvent.click(screen.getByRole("button", { name: "Close" }));
    expect(onClose).not.toHaveBeenCalled();
    expect(screen.getByRole("button", { name: "Edit panel" })).toBeInTheDocument();
    expect(screen.queryByText("You have unsaved changes. Discard them?")).not.toBeInTheDocument();
  });

  it("✕ button in edit mode with unsaved changes shows discard warning; confirming returns to view mode", () => {
    const onClose = jest.fn();
    renderModal(onClose);
    fireEvent.click(screen.getByRole("button", { name: "Edit panel" }));
    fireEvent.change(screen.getByLabelText("Revenue transparency"), {
      target: { value: "50" },
    });
    fireEvent.click(screen.getByRole("button", { name: "Close" }));
    expect(screen.getByText("You have unsaved changes. Discard them?")).toBeInTheDocument();
    fireEvent.click(screen.getByRole("button", { name: /Discard/i }));
    expect(onClose).not.toHaveBeenCalled();
    expect(screen.getByRole("button", { name: "Edit panel" })).toBeInTheDocument();
  });

  it("title field is pre-filled with the current panel title", () => {
    renderModal();
    fireEvent.click(screen.getByRole("button", { name: "Edit panel" }));
    const titleInput = screen.getByLabelText("Panel title") as HTMLInputElement;
    expect(titleInput.value).toBe("Revenue");
  });

  // 2.2 — Title update dispatched on save
  it("saving with a changed title dispatches the updated title via accumulatePanelUpdate", async () => {
    const onClose = jest.fn();
    const { store } = renderModal(onClose);

    fireEvent.click(screen.getByRole("button", { name: "Edit panel" }));
    fireEvent.change(screen.getByLabelText("Panel title"), {
      target: { value: "New Title" },
    });

    fireEvent.click(screen.getByRole("button", { name: "Save panel settings" }));

    await waitFor(() =>
      expect(screen.getByRole("button", { name: "Edit panel" })).toBeInTheDocument(),
    );
    expect(onClose).not.toHaveBeenCalled();
    expect(store.getState().panels.pendingPanelUpdates["p1"]).toBeDefined();
    expect(store.getState().panels.pendingPanelUpdates["p1"].title).toBe("New Title");
  });

  // Task 5.5 — saving appearance dispatches accumulatePanelUpdate, transitions to view mode
  it("dispatches accumulatePanelUpdate and transitions to view mode on Save without calling the service", async () => {
    const onClose = jest.fn();
    const { store } = renderModal(onClose);

    fireEvent.click(screen.getByRole("button", { name: "Edit panel" }));
    fireEvent.change(screen.getByLabelText("Revenue background color"), {
      target: { value: "#000000" },
    });

    fireEvent.click(screen.getByRole("button", { name: "Save panel settings" }));

    await waitFor(() =>
      expect(screen.getByRole("button", { name: "Edit panel" })).toBeInTheDocument(),
    );
    expect(onClose).not.toHaveBeenCalled();

    expect(updateAppearanceMock).not.toHaveBeenCalled();
    expect(store.getState().panels.pendingPanelUpdates["p1"]).toBeDefined();
    expect(store.getState().panels.pendingPanelUpdates["p1"].appearance?.background).toBe(
      "#000000",
    );
  });

  // Task 2.3 — Cancel with no changes transitions to view mode (not close)
  it("Cancel with no changes transitions to view mode (not close)", () => {
    const onClose = jest.fn();
    renderModal(onClose);
    fireEvent.click(screen.getByRole("button", { name: "Edit panel" }));
    fireEvent.click(screen.getByRole("button", { name: /Cancel/i }));

    expect(screen.getByRole("button", { name: "Edit panel" })).toBeInTheDocument();
    expect(onClose).not.toHaveBeenCalled();
    expect(updateAppearanceMock).not.toHaveBeenCalled();
  });

  it("shows discard warning when Cancel is clicked with unsaved appearance changes", () => {
    renderModal();

    fireEvent.click(screen.getByRole("button", { name: "Edit panel" }));
    fireEvent.change(screen.getByLabelText("Revenue transparency"), {
      target: { value: "50" },
    });

    fireEvent.click(screen.getByRole("button", { name: /Cancel/i }));

    expect(screen.getByText("You have unsaved changes. Discard them?")).toBeInTheDocument();
  });

  // Task 2.4 — Confirming discard returns to view mode (not close)
  it("confirming discard returns to view mode (not close)", () => {
    const onClose = jest.fn();
    renderModal(onClose);

    fireEvent.click(screen.getByRole("button", { name: "Edit panel" }));
    fireEvent.change(screen.getByLabelText("Revenue transparency"), {
      target: { value: "50" },
    });

    fireEvent.click(screen.getByRole("button", { name: /Cancel/i }));
    fireEvent.click(screen.getByRole("button", { name: /Discard/i }));

    expect(screen.getByRole("button", { name: "Edit panel" })).toBeInTheDocument();
    expect(onClose).not.toHaveBeenCalled();
  });
});
