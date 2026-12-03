import { act, fireEvent, screen, waitFor } from "@testing-library/react";
import { renderWithStore } from "../../../test/renderWithStore";
import { OutputPicker } from "./OutputPicker";
import {
  createPanel as createPanelRequest,
  fetchPanels as fetchPanelsRequest,
  patchPanelOutputId as patchPanelOutputIdRequest,
} from "../services/panelService";
import { listAllOutputs, listOutputPanels } from "../../pipelines/services/outputService";
import { getPipelines } from "../../pipelines/services/pipelineService";
import {
  defaultMeta,
  makeOutput,
  pipelinesState,
  baseDashboardsState,
} from "../test/OutputPickerHelpers";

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

  it("keyboard focus is not hijacked by a mouseenter firing on another card mid-navigation — HEL-909 CR1/CR4 round 2", async () => {
    listAllOutputsMock.mockResolvedValue([
      makeOutput({ id: "output-1", pipelineId: "pipe-1", name: "Alpha" }),
      makeOutput({ id: "output-2", pipelineId: "pipe-1", name: "Bravo" }),
      makeOutput({ id: "output-3", pipelineId: "pipe-1", name: "Charlie" }),
      makeOutput({ id: "output-4", pipelineId: "pipe-1", name: "Delta" }),
    ]);
    fetchPanelsMock.mockResolvedValue([]);

    renderWithStore(
      <OutputPicker dashboardId="dashboard-1" currentDashboardPanels={[]} onClose={jest.fn()} />,
      { dashboards: baseDashboardsState, panels: { items: [] }, pipelines: pipelinesState },
    );

    await waitFor(() => expect(screen.getByText("Delta")).toBeInTheDocument());

    const alpha = screen.getByRole("option", { name: /Alpha/ });
    const search = screen.getByRole("searchbox", { name: "Search outputs" });
    search.focus();
    expect(search).toHaveAttribute("aria-activedescendant", alpha.id);

    const inner = search.closest(".output-picker__inner")!;

    // Simulates `scrollIntoView` moving a stationary cursor over an unrelated
    // card mid-navigation — the browser fires a real `mouseenter` on whatever
    // card ends up under the pointer. This must NOT move keyboard focus.
    await act(async () => {
      fireEvent.keyDown(inner, { key: "ArrowDown" }); // -> Bravo (index 1)
      fireEvent.mouseEnter(alpha); // pointer parked over Alpha (index 0)
    });
    const bravo = screen.getByRole("option", { name: /Bravo/ });
    expect(search).toHaveAttribute("aria-activedescendant", bravo.id);

    await act(async () => {
      fireEvent.keyDown(inner, { key: "ArrowDown" }); // -> Charlie (index 2)
    });
    const charlie = screen.getByRole("option", { name: /Charlie/ });
    expect(search).toHaveAttribute("aria-activedescendant", charlie.id);

    await act(async () => {
      fireEvent.keyDown(inner, { key: "ArrowDown" }); // -> Delta (index 3)
    });
    const delta = screen.getByRole("option", { name: /Delta/ });
    expect(search).toHaveAttribute("aria-activedescendant", delta.id);
    expect(delta).toHaveAttribute("aria-selected", "true");

    // Hover must never paint the accent focus ring — only the keyboard-
    // focused card gets `--card--focused`.
    expect(alpha.className).not.toMatch(/output-picker__card--focused/);
    expect(alpha.className).toMatch(/output-picker__card--hovered/);
  });

  it("gives every Output card an accessible name naming the Output and its pipeline", async () => {
    listAllOutputsMock.mockResolvedValue([
      makeOutput({ id: "output-1", pipelineId: "pipe-1", name: "Throughput" }),
    ]);

    renderWithStore(
      <OutputPicker dashboardId="dashboard-1" currentDashboardPanels={[]} onClose={jest.fn()} />,
      { dashboards: baseDashboardsState, panels: { items: [] }, pipelines: pipelinesState },
    );

    await waitFor(() =>
      expect(
        screen.getByRole("option", { name: "Throughput (Revenue Pipeline)" }),
      ).toBeInTheDocument(),
    );
  });

  // HEL-909 CR5: a rejected create must surface a visible message, not fail
  // silently (`OutputPicker.tsx`'s prior bare `catch {}`).
  it("surfaces a visible error when placing an Output fails", async () => {
    listAllOutputsMock.mockResolvedValue([
      makeOutput({ id: "output-1", pipelineId: "pipe-1", name: "Throughput" }),
    ]);
    createPanelMock.mockRejectedValue(new Error("network error"));

    renderWithStore(
      <OutputPicker dashboardId="dashboard-1" currentDashboardPanels={[]} onClose={jest.fn()} />,
      { dashboards: baseDashboardsState, panels: { items: [] }, pipelines: pipelinesState },
    );

    await waitFor(() => expect(screen.getByText("Throughput")).toBeInTheDocument());
    fireEvent.click(screen.getByRole("option", { name: /Throughput \(Revenue Pipeline\)/ }));

    await waitFor(() =>
      expect(screen.getByRole("alert")).toHaveTextContent(/Failed to add panel/i),
    );
  });

  // HEL-909 CR4: swap mode PATCHes through `panelService.patchPanelOutputId`
  // (the normal service/thunk path), not an inline dynamic `httpClient` import.
  it("swaps an Output through panelService.patchPanelOutputId, not an inline PATCH", async () => {
    listAllOutputsMock.mockResolvedValue([
      makeOutput({ id: "output-1", pipelineId: "pipe-1", name: "Throughput" }),
    ]);
    patchPanelOutputIdMock.mockResolvedValue({
      id: "panel-1",
      dashboardId: "dashboard-1",
      title: "Panel",
      type: "output",
      config: { outputId: "output-1", controls: [] },
      meta: defaultMeta,
      appearance: { background: "transparent", color: "inherit", transparency: 0 },
    });
    fetchPanelsMock.mockResolvedValue([]);

    const onClose = jest.fn();
    renderWithStore(
      <OutputPicker
        dashboardId="dashboard-1"
        currentDashboardPanels={[]}
        onClose={onClose}
        mode="swap"
        swapPanelId="panel-existing"
      />,
      { dashboards: baseDashboardsState, panels: { items: [] }, pipelines: pipelinesState },
    );

    await waitFor(() => expect(screen.getByText("Throughput")).toBeInTheDocument());
    fireEvent.click(screen.getByRole("option", { name: /Throughput \(Revenue Pipeline\)/ }));

    await waitFor(() =>
      expect(patchPanelOutputIdMock).toHaveBeenCalledWith("panel-existing", "output-1"),
    );
    await waitFor(() => expect(onClose).toHaveBeenCalled());
  });

  // HEL-909 CR5: a rejected swap must also surface a visible message.
  it("surfaces a visible error when swapping an Output fails", async () => {
    listAllOutputsMock.mockResolvedValue([
      makeOutput({ id: "output-1", pipelineId: "pipe-1", name: "Throughput" }),
    ]);
    patchPanelOutputIdMock.mockRejectedValue(new Error("network error"));

    renderWithStore(
      <OutputPicker
        dashboardId="dashboard-1"
        currentDashboardPanels={[]}
        onClose={jest.fn()}
        mode="swap"
        swapPanelId="panel-existing"
      />,
      { dashboards: baseDashboardsState, panels: { items: [] }, pipelines: pipelinesState },
    );

    await waitFor(() => expect(screen.getByText("Throughput")).toBeInTheDocument());
    fireEvent.click(screen.getByRole("option", { name: /Throughput \(Revenue Pipeline\)/ }));

    await waitFor(() =>
      expect(screen.getByRole("alert")).toHaveTextContent(/Failed to swap output/i),
    );
  });

  // HEL-909 CR2 (evaluation-2.md finding 2): placement counts must come
  // straight off `output.panelCount` in the `GET /api/outputs` list
  // response, not a per-Output `GET /api/outputs/:id/panels` fetch -- the
  // prior N+1 loop self-rate-limited (429s) on a realistic Output count.
  // Asserting `listOutputPanels` is never called, while the count still
  // renders correctly, is genuinely red-capable: pre-fix code called
  // `listOutputPanels` once per Output and ignored `output.panelCount`
  // entirely.
  it("renders the placement count from output.panelCount without fetching per-Output placements", async () => {
    listAllOutputsMock.mockResolvedValue([
      makeOutput({ id: "output-1", pipelineId: "pipe-1", name: "Throughput", panelCount: 3 }),
    ]);

    renderWithStore(
      <OutputPicker dashboardId="dashboard-1" currentDashboardPanels={[]} onClose={jest.fn()} />,
      { dashboards: baseDashboardsState, panels: { items: [] }, pipelines: pipelinesState },
    );

    await waitFor(() => expect(screen.getByText("3 placements")).toBeInTheDocument());
    expect(listOutputPanelsMock).not.toHaveBeenCalled();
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

  it("shows a Form card alongside the content-panel kinds in place mode", async () => {
    listAllOutputsMock.mockResolvedValue([]);
    renderWithStore(
      <OutputPicker dashboardId="dashboard-1" currentDashboardPanels={[]} onClose={jest.fn()} />,
      { dashboards: baseDashboardsState, panels: { items: [] }, pipelines: pipelinesState },
    );

    expect(await screen.findByRole("option", { name: /Add Form panel/ })).toBeInTheDocument();
  });

  it("does not show a Form card (or any content row) in swap mode", async () => {
    listAllOutputsMock.mockResolvedValue([]);
    renderWithStore(
      <OutputPicker
        dashboardId="dashboard-1"
        currentDashboardPanels={[]}
        onClose={jest.fn()}
        mode="swap"
        swapPanelId="panel-1"
      />,
      { dashboards: baseDashboardsState, panels: { items: [] }, pipelines: pipelinesState },
    );

    await waitFor(() => expect(listAllOutputsMock).toHaveBeenCalled());
    expect(screen.queryByRole("option", { name: /Add Form panel/ })).not.toBeInTheDocument();
  });

  it("activating Form switches to the dataset step, lists and filters datasets", async () => {
    listAllOutputsMock.mockResolvedValue([]);
    renderWithStore(
      <OutputPicker dashboardId="dashboard-1" currentDashboardPanels={[]} onClose={jest.fn()} />,
      {
        dashboards: baseDashboardsState,
        panels: { items: [] },
        pipelines: pipelinesState,
        sources: datasetSourcesState,
      },
    );

    fireEvent.click(await screen.findByRole("option", { name: /Add Form panel/ }));

    expect(await screen.findByRole("option", { name: "Orders" })).toBeInTheDocument();
    expect(screen.getByRole("option", { name: "Shipments" })).toBeInTheDocument();

    fireEvent.change(screen.getByLabelText("Search datasets"), { target: { value: "Ship" } });
    expect(screen.queryByRole("option", { name: "Orders" })).not.toBeInTheDocument();
    expect(screen.getByRole("option", { name: "Shipments" })).toBeInTheDocument();
  });
});
