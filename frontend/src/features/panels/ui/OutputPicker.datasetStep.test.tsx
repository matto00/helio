import { fireEvent, screen, waitFor } from "@testing-library/react";
import { renderWithStore } from "../../../test/renderWithStore";
import { OutputPicker } from "./OutputPicker";
import {
  createPanel as createPanelRequest,
  fetchPanels as fetchPanelsRequest,
  patchPanelOutputId as patchPanelOutputIdRequest,
} from "../services/panelService";
import { listAllOutputs, listOutputPanels } from "../../pipelines/services/outputService";
import { getPipelines } from "../../pipelines/services/pipelineService";
import { defaultMeta, pipelinesState, baseDashboardsState } from "../test/OutputPickerHelpers";

jest.mock("../services/panelService", () => ({
  createPanel: jest.fn(),
  fetchPanels: jest.fn(),
  patchPanelOutputId: jest.fn(),
}));

jest.mock("../../pipelines/services/outputService", () => ({
  listAllOutputs: jest.fn(),
  listOutputPanels: jest.fn(),
}));

jest.mock("../../pipelines/services/pipelineService", () => ({
  getPipelines: jest.fn(),
}));

const createPanelMock = jest.mocked(createPanelRequest);

const fetchPanelsMock = jest.mocked(fetchPanelsRequest);

const patchPanelOutputIdMock = jest.mocked(patchPanelOutputIdRequest);

const listAllOutputsMock = jest.mocked(listAllOutputs);

const listOutputPanelsMock = jest.mocked(listOutputPanels);

const getPipelinesMock = jest.mocked(getPipelines);

describe("OutputPicker", () => {
  beforeEach(() => {
    // `Modal` uses <dialog> showModal/close, which jsdom doesn't implement.
    HTMLDialogElement.prototype.showModal = jest.fn(function (this: HTMLDialogElement) {
      this.setAttribute("open", "");
    });
    HTMLDialogElement.prototype.close = jest.fn(function (this: HTMLDialogElement) {
      this.removeAttribute("open");
    });
    createPanelMock.mockReset();
    fetchPanelsMock.mockReset();
    patchPanelOutputIdMock.mockReset();
    listAllOutputsMock.mockReset();
    listOutputPanelsMock.mockReset();
    listOutputPanelsMock.mockResolvedValue([]);
    getPipelinesMock.mockReset();
    getPipelinesMock.mockResolvedValue([]);
  });

  // HEL-1084 task 4.10 — the Form entry.
  const datasetSourcesState = {
    items: [
      {
        id: "ds-1",
        type: "dataset" as const,
        name: "Orders",
        createdAt: "",
        updatedAt: "",
        inferredSchema: [],
      },
      {
        id: "ds-2",
        type: "dataset" as const,
        name: "Shipments",
        createdAt: "",
        updatedAt: "",
        inferredSchema: [],
      },
    ],
    status: "succeeded" as const,
  };

  it("dataset step is keyboard-operable: arrow/Enter/Back", async () => {
    createPanelMock.mockResolvedValue({
      id: "panel-2",
      dashboardId: "dashboard-1",
      title: "Shipments",
      type: "form" as const,
      config: { dataSourceId: "ds-2", fields: [], submit: { writeMode: "append" } },
      meta: defaultMeta,
      appearance: { background: "transparent", color: "inherit", transparency: 0 },
    });
    fetchPanelsMock.mockResolvedValue([]);
    listAllOutputsMock.mockResolvedValue([]);
    const onClose = jest.fn();
    renderWithStore(
      <OutputPicker dashboardId="dashboard-1" currentDashboardPanels={[]} onClose={onClose} />,
      {
        dashboards: baseDashboardsState,
        panels: { items: [] },
        pipelines: pipelinesState,
        sources: datasetSourcesState,
      },
    );

    fireEvent.click(await screen.findByRole("option", { name: /Add Form panel/ }));
    const searchInput = await screen.findByLabelText("Search datasets");

    fireEvent.keyDown(searchInput.closest(".output-picker__inner") as HTMLElement, {
      key: "ArrowDown",
    });
    fireEvent.keyDown(searchInput.closest(".output-picker__inner") as HTMLElement, {
      key: "Enter",
    });

    await waitFor(() =>
      expect(createPanelMock).toHaveBeenCalledWith("dashboard-1", "form", "Shipments", undefined, {
        dataSourceId: "ds-2",
        fields: [],
        submit: { writeMode: "append" },
      }),
    );
    await waitFor(() => expect(onClose).toHaveBeenCalled());
  });

  it("shows an empty-state CTA to create a dataset when none exist", async () => {
    listAllOutputsMock.mockResolvedValue([]);
    renderWithStore(
      <OutputPicker dashboardId="dashboard-1" currentDashboardPanels={[]} onClose={jest.fn()} />,
      {
        dashboards: baseDashboardsState,
        panels: { items: [] },
        pipelines: pipelinesState,
        sources: { items: [], status: "succeeded" as const },
      },
    );

    fireEvent.click(await screen.findByRole("option", { name: /Add Form panel/ }));
    expect(await screen.findByText("No dataset yet")).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "New dataset" })).toBeInTheDocument();
  });

  it("choosing a dataset creates a form panel bound to it, with type: form and a bound config", async () => {
    createPanelMock.mockResolvedValue({
      id: "panel-2",
      dashboardId: "dashboard-1",
      title: "Orders",
      type: "form" as const,
      config: { dataSourceId: "ds-1", fields: [], submit: { writeMode: "append" } },
      meta: defaultMeta,
      appearance: { background: "transparent", color: "inherit", transparency: 0 },
    });
    fetchPanelsMock.mockResolvedValue([]);
    listAllOutputsMock.mockResolvedValue([]);
    const onClose = jest.fn();
    renderWithStore(
      <OutputPicker dashboardId="dashboard-1" currentDashboardPanels={[]} onClose={onClose} />,
      {
        dashboards: baseDashboardsState,
        panels: { items: [] },
        pipelines: pipelinesState,
        sources: datasetSourcesState,
      },
    );

    fireEvent.click(await screen.findByRole("option", { name: /Add Form panel/ }));
    fireEvent.click(await screen.findByRole("option", { name: "Orders" }));

    await waitFor(() =>
      expect(createPanelMock).toHaveBeenCalledWith("dashboard-1", "form", "Orders", undefined, {
        dataSourceId: "ds-1",
        fields: [],
        submit: { writeMode: "append" },
      }),
    );
    await waitFor(() => expect(onClose).toHaveBeenCalled());
  });
});
