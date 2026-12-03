import { fireEvent, screen, waitFor } from "@testing-library/react";
import { updatePanelAppearance as updatePanelAppearanceRequest } from "../../services/panelService";
import { updatePanelDivider as updatePanelDividerRequest } from "../../services/panelService";
import { updatePanelForm as updatePanelFormRequest } from "../../services/panelService";
import { uploadPanelImage as uploadPanelImageRequest } from "../../services/panelService";
import { getOutputById as getOutputByIdRequest } from "../../../pipelines/services/outputService";
import { fetchDatasetSchema as fetchDatasetSchemaRequest } from "../../../sources/services/dataSourceService";
import { renderWithStore } from "../../../../test/renderWithStore";
import { testUser } from "../../../../test/tabsTestStore";
import { makeDividerPanel, makeFormPanel } from "../../../../test/panelFixtures";
import type { Output } from "../../../pipelines/types/output";
import { PanelDetailModal } from "./PanelDetailModal";
import { ownDashboardsInThisFile } from "../../../../test/seedOwnedDashboard";
import { panelBaseFields, testPanel, dividerTestPanel } from "../../test/PanelDetailModalHelpers";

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

// Divider panel whose color is null (DB default — uses CSS design token at render time)
const dividerTestPanelNullColor = makeDividerPanel({
  ...panelBaseFields,
  config: { orientation: "horizontal", weight: 1 },
});

const formTestPanel = makeFormPanel({
  ...panelBaseFields,
  config: {
    dataSourceId: "ds-1",
    fields: [{ sourceField: "quantity", control: "number" }],
    submit: { writeMode: "append" },
  },
});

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

function renderDividerModalNullColor(onClose = jest.fn()) {
  setupDialog();
  return renderWithStore(<PanelDetailModal panel={dividerTestPanelNullColor} onClose={onClose} />);
}

function renderFormModal(onClose = jest.fn()) {
  setupDialog();
  return renderWithStore(<PanelDetailModal panel={formTestPanel} onClose={onClose} />, {
    auth: { currentUser: testUser(undefined, formTestPanel.ownerId) },
    sources: {
      items: [
        {
          id: "ds-1",
          type: "dataset",
          name: "Orders",
          createdAt: "2026-01-01T00:00:00Z",
          updatedAt: "2026-01-01T00:00:00Z",
          inferredSchema: [],
        },
      ],
      status: "succeeded",
    },
  });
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

  it("keeps the modal open when 'Keep editing' is clicked", () => {
    const onClose = jest.fn();
    renderModal(onClose);

    fireEvent.click(screen.getByRole("button", { name: "Edit panel" }));
    fireEvent.change(screen.getByLabelText("Revenue transparency"), {
      target: { value: "50" },
    });

    fireEvent.click(screen.getByRole("button", { name: /Cancel/i }));
    fireEvent.click(screen.getByRole("button", { name: /Keep editing/i }));

    expect(onClose).not.toHaveBeenCalled();
    expect(screen.queryByText("You have unsaved changes. Discard them?")).not.toBeInTheDocument();
  });

  // Task 2.5 — Escape key in edit mode with no changes returns to view mode
  it("Escape key in edit mode with no changes returns to view mode", () => {
    renderModal();
    fireEvent.click(screen.getByRole("button", { name: "Edit panel" }));

    const dialog = document.querySelector("dialog")!;
    fireEvent(dialog, new Event("cancel", { cancelable: true }));

    expect(screen.getByRole("button", { name: "Edit panel" })).toBeInTheDocument();
  });

  // Task 2.6 — Escape key in edit mode with unsaved changes shows discard warning; confirming returns to view mode
  it("Escape key in edit mode with unsaved changes shows discard warning; confirming returns to view mode", () => {
    renderModal();
    fireEvent.click(screen.getByRole("button", { name: "Edit panel" }));
    fireEvent.change(screen.getByLabelText("Revenue transparency"), {
      target: { value: "50" },
    });

    const dialog = document.querySelector("dialog")!;
    fireEvent(dialog, new Event("cancel", { cancelable: true }));

    expect(screen.getByText("You have unsaved changes. Discard them?")).toBeInTheDocument();

    fireEvent.click(screen.getByRole("button", { name: /Discard/i }));

    expect(screen.getByRole("button", { name: "Edit panel" })).toBeInTheDocument();
  });

  // Task 2.7 — "Unsaved changes" indicator appears in header after modifying a field
  it("Unsaved changes indicator appears in header after modifying a field in edit mode", () => {
    renderModal();
    fireEvent.click(screen.getByRole("button", { name: "Edit panel" }));

    expect(screen.queryByText("Unsaved changes")).not.toBeInTheDocument();

    fireEvent.change(screen.getByLabelText("Revenue transparency"), {
      target: { value: "50" },
    });

    expect(screen.getByText("Unsaved changes")).toBeInTheDocument();
  });

  // Task 2.8 — "Unsaved changes" indicator not shown when no fields are changed
  it("Unsaved changes indicator not shown when no fields are changed in edit mode", () => {
    renderModal();
    fireEvent.click(screen.getByRole("button", { name: "Edit panel" }));

    expect(screen.queryByText("Unsaved changes")).not.toBeInTheDocument();
  });

  // Task 2.9 — Changing a field does not dispatch any API call until Save is clicked
  it("changing a field in edit mode does not dispatch any API call until Save is clicked", () => {
    renderModal();
    fireEvent.click(screen.getByRole("button", { name: "Edit panel" }));

    fireEvent.change(screen.getByLabelText("Revenue background color"), {
      target: { value: "#ff0000" },
    });

    expect(updateAppearanceMock).not.toHaveBeenCalled();
    expect(updateDividerMock).not.toHaveBeenCalled();
  });

  describe("Divider section", () => {
    it("shows Divider section heading for divider panels in edit mode", () => {
      renderDividerModal();
      fireEvent.click(screen.getByRole("button", { name: "Edit panel" }));
      expect(screen.getByRole("heading", { name: "Divider" })).toBeInTheDocument();
    });

    it("does not show Divider section for non-divider panels", () => {
      renderModal();
      fireEvent.click(screen.getByRole("button", { name: "Edit panel" }));
      expect(screen.queryByRole("heading", { name: "Divider" })).not.toBeInTheDocument();
    });

    it("shows divider orientation, weight, and color controls in edit mode", () => {
      renderDividerModal();
      fireEvent.click(screen.getByRole("button", { name: "Edit panel" }));
      expect(screen.getByLabelText("Divider orientation")).toBeInTheDocument();
      expect(screen.getByLabelText("Divider weight")).toBeInTheDocument();
      expect(screen.getByLabelText("Divider color")).toBeInTheDocument();
    });

    it("does not show divider controls when the panel is output-kind", () => {
      renderModal();
      expect(screen.queryByLabelText("Divider orientation")).not.toBeInTheDocument();
      expect(screen.queryByLabelText("Divider weight")).not.toBeInTheDocument();
      expect(screen.queryByLabelText("Divider color")).not.toBeInTheDocument();
    });

    it("shows a unified Save button in edit mode", () => {
      renderDividerModal();
      fireEvent.click(screen.getByRole("button", { name: "Edit panel" }));
      expect(screen.getByRole("button", { name: "Save panel settings" })).toBeInTheDocument();
    });
  });
});

describe("PanelDetailModal -- divider panel", () => {
  beforeEach(() => {
    updateAppearanceMock.mockReset();
    updateDividerMock.mockReset();
    getOutputByIdMock.mockReset();
    getOutputByIdMock.mockResolvedValue(testOutput);
  });

  it("shows Divider section controls in edit mode for divider panels", () => {
    renderDividerModal();
    fireEvent.click(screen.getByRole("button", { name: "Edit panel" }));
    expect(screen.getByLabelText("Divider orientation")).toBeInTheDocument();
    expect(screen.getByLabelText("Divider weight")).toBeInTheDocument();
    expect(screen.getByLabelText("Divider color")).toBeInTheDocument();
  });

  it("does not show divider controls in view mode", () => {
    renderDividerModal();
    expect(screen.queryByLabelText("Divider orientation")).not.toBeInTheDocument();
  });

  it("preserves null color when other divider settings change: sends null instead of #cccccc", async () => {
    // When dividerColor is null in the DB, the picker shows #cccccc as a UI fallback.
    // If the user changes another field (e.g. weight) but leaves color at the fallback,
    // null must be passed — not "#cccccc" — so the CSS design-token default stays active.
    updateDividerMock.mockResolvedValue(
      makeDividerPanel({
        ...panelBaseFields,
        config: { orientation: "horizontal", weight: 2 },
      }),
    );
    renderDividerModalNullColor();

    fireEvent.click(screen.getByRole("button", { name: "Edit panel" }));
    fireEvent.change(screen.getByLabelText("Divider weight"), { target: { value: "2" } });
    fireEvent.click(screen.getByRole("button", { name: "Save panel settings" }));

    await waitFor(() =>
      expect(updateDividerMock).toHaveBeenCalledWith(
        dividerTestPanelNullColor.id,
        "horizontal",
        2,
        null, // null preserved — not "#cccccc"
      ),
    );
    await waitFor(() =>
      expect(screen.getByRole("button", { name: "Edit panel" })).toBeInTheDocument(),
    );
  });

  it("passes an explicit color through when the user picks a non-fallback value", async () => {
    updateDividerMock.mockResolvedValue(
      makeDividerPanel({
        ...panelBaseFields,
        config: { orientation: "horizontal", weight: 1, color: "#ff0000" },
      }),
    );
    renderDividerModal();

    fireEvent.click(screen.getByRole("button", { name: "Edit panel" }));
    fireEvent.change(screen.getByLabelText("Divider color"), { target: { value: "#ff0000" } });
    fireEvent.click(screen.getByRole("button", { name: "Save panel settings" }));

    await waitFor(() =>
      expect(updateDividerMock).toHaveBeenCalledWith(
        dividerTestPanel.id,
        "horizontal",
        1,
        "#ff0000",
      ),
    );
    await waitFor(() =>
      expect(screen.getByRole("button", { name: "Edit panel" })).toBeInTheDocument(),
    );
  });
});

// HEL-1084 task 4.11 — a form panel renders the builder (not an empty body),
// an edit marks the sheet dirty, Save calls the form thunk. C5: the
// `isFormPanel` arm in both if-chains is what makes this pass — removing
// either arm (mutation evidence in mutation-evidence.md) makes this red.
describe("PanelDetailModal — form panel", () => {
  // HEL-1085 design.md D1 — view mode already reaches `PanelContent` (`:412`), so no third
  // if-chain arm is needed there; this proves it.
  it("view mode renders the configured form's fields, not an empty body", async () => {
    renderFormModal();
    expect(await screen.findByRole("form")).toBeInTheDocument();
    expect(screen.getByRole("spinbutton")).toBeInTheDocument();
  });

  it("renders the form builder as the kind-specific section, not an empty body", async () => {
    renderFormModal();
    fireEvent.click(screen.getByRole("button", { name: "Edit panel" }));

    expect(await screen.findByRole("heading", { name: "Form" })).toBeInTheDocument();
    expect(screen.getByLabelText("Bound dataset")).toBeInTheDocument();
  });

  it("marks the sheet dirty on a builder edit and Save calls the form thunk", async () => {
    renderFormModal();
    fireEvent.click(screen.getByRole("button", { name: "Edit panel" }));
    await screen.findByRole("heading", { name: "Form" });

    await waitFor(() => expect(screen.getByRole("button", { name: "Add field" })).toBeEnabled());
    fireEvent.click(screen.getByRole("button", { name: "Add field" }));

    updateFormMock.mockResolvedValue(formTestPanel);
    fireEvent.click(screen.getByRole("button", { name: "Save panel settings" }));

    await waitFor(() => expect(updateFormMock).toHaveBeenCalled());
  });
});
