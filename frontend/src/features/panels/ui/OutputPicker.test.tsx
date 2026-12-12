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

  // HEL-909 evaluator cycle-1 finding 4 / CR3: the fixture above preloads
  // `pipelines.items` into the store directly, which the real app never
  // does on the dashboard route -- that ambient state let the grouping
  // assertion above pass while the shipped picker rendered the literal
  // "Pipeline" placeholder for every group. This test starts `pipelines` at
  // its real cold-boot shape (`status: "idle"`, empty `items`) and asserts
  // the real names still appear once `useOutputPickerData` loads them
  // itself -- it must fail against pre-fix code (no `fetchPipelines()`
  // dispatch at all).
  it("resolves real pipeline names with no preloaded pipelines slice (not the 'Pipeline' placeholder)", async () => {
    listAllOutputsMock.mockResolvedValue([
      makeOutput({ id: "output-1", pipelineId: "pipe-1", name: "Throughput" }),
    ]);
    getPipelinesMock.mockResolvedValue([
      {
        id: "pipe-1",
        accessRole: "owner",
        name: "Revenue Pipeline",
        roots: [{ id: "root-1", dataSourceId: "src-1", dataSourceName: "Source" }],
        lastRunStatus: null,
        lastRunAt: null,
        lastRunRowCount: null,
      },
    ]);

    renderWithStore(
      <OutputPicker dashboardId="dashboard-1" currentDashboardPanels={[]} onClose={jest.fn()} />,
      {
        dashboards: baseDashboardsState,
        panels: { items: [] },
        pipelines: { items: [], status: "idle" as const },
      },
    );

    await waitFor(() => expect(screen.getByText("Revenue Pipeline")).toBeInTheDocument());
    expect(screen.queryByText("Pipeline", { exact: true })).not.toBeInTheDocument();
  });

  it("groups Outputs by their pipeline", async () => {
    listAllOutputsMock.mockResolvedValue([
      makeOutput({ id: "output-1", pipelineId: "pipe-1", name: "Throughput" }),
      makeOutput({ id: "output-2", pipelineId: "pipe-2", name: "Signups" }),
    ]);

    renderWithStore(
      <OutputPicker dashboardId="dashboard-1" currentDashboardPanels={[]} onClose={jest.fn()} />,
      { dashboards: baseDashboardsState, panels: { items: [] }, pipelines: pipelinesState },
    );

    await waitFor(() => expect(screen.getByText("Revenue Pipeline")).toBeInTheDocument());
    expect(screen.getByText("Signups Pipeline")).toBeInTheDocument();
    expect(
      screen.getByRole("option", { name: /Throughput \(Revenue Pipeline\)/ }),
    ).toBeInTheDocument();
    expect(
      screen.getByRole("option", { name: /Signups \(Signups Pipeline\)/ }),
    ).toBeInTheDocument();
  });

  // HEL-2077: the picker reads the pipelines the user OWNS; a pipeline shared with them is in the loaded list but its name
  // is never resolved here (the owned-only selector), so its group keeps the placeholder.
  it("resolves the name of an owned pipeline, not of a pipeline shared with the user", async () => {
    listAllOutputsMock.mockResolvedValue([
      makeOutput({ id: "output-1", pipelineId: "pipe-1", name: "Throughput" }),
      makeOutput({ id: "output-9", pipelineId: "pipe-shared", name: "Theirs" }),
    ]);
    renderWithStore(
      <OutputPicker dashboardId="dashboard-1" currentDashboardPanels={[]} onClose={jest.fn()} />,
      {
        dashboards: baseDashboardsState,
        panels: { items: [] },
        pipelines: {
          ...pipelinesState,
          items: [
            ...pipelinesState.items,
            {
              id: "pipe-shared",
              accessRole: "viewer" as const,
              ownerId: "other",
              name: "Shared Pipeline",
              roots: [],
              lastRunStatus: null,
              lastRunAt: null,
              lastRunRowCount: null,
            },
          ],
        },
      },
    );
    await waitFor(() => expect(screen.getByText("Revenue Pipeline")).toBeInTheDocument());
    expect(screen.queryByText("Shared Pipeline")).not.toBeInTheDocument();
  });

  it("marks an Output already placed on the current dashboard", async () => {
    listAllOutputsMock.mockResolvedValue([
      makeOutput({ id: "output-1", pipelineId: "pipe-1", name: "Throughput" }),
    ]);

    const currentPanel = {
      id: "panel-1",
      dashboardId: "dashboard-1",
      title: "Throughput",
      type: "output" as const,
      config: { outputId: "output-1", controls: [] },
      meta: defaultMeta,
      appearance: { background: "transparent", color: "inherit", transparency: 0 },
    };

    renderWithStore(
      <OutputPicker
        dashboardId="dashboard-1"
        currentDashboardPanels={[currentPanel]}
        onClose={jest.fn()}
      />,
      { dashboards: baseDashboardsState, panels: { items: [] }, pipelines: pipelinesState },
    );

    await waitFor(() =>
      expect(
        screen.getByRole("option", {
          name: /Throughput \(Revenue Pipeline\), already on this board/,
        }),
      ).toBeInTheDocument(),
    );
    expect(screen.getByText("On this board")).toBeInTheDocument();
  });

  it("filters the grouped list by search query", async () => {
    listAllOutputsMock.mockResolvedValue([
      makeOutput({ id: "output-1", pipelineId: "pipe-1", name: "Throughput" }),
      makeOutput({ id: "output-2", pipelineId: "pipe-2", name: "Signups" }),
    ]);

    renderWithStore(
      <OutputPicker dashboardId="dashboard-1" currentDashboardPanels={[]} onClose={jest.fn()} />,
      { dashboards: baseDashboardsState, panels: { items: [] }, pipelines: pipelinesState },
    );

    await waitFor(() => expect(screen.getByText("Throughput")).toBeInTheDocument());

    fireEvent.change(screen.getByRole("searchbox", { name: "Search outputs" }), {
      target: { value: "signups" },
    });

    expect(screen.queryByText("Throughput")).not.toBeInTheDocument();
    expect(screen.getByText("Signups")).toBeInTheDocument();
  });

  it("places the focused Output on Enter after arrow-key navigation", async () => {
    listAllOutputsMock.mockResolvedValue([
      makeOutput({ id: "output-1", pipelineId: "pipe-1", name: "Throughput" }),
      makeOutput({ id: "output-2", pipelineId: "pipe-1", name: "Signups" }),
    ]);
    createPanelMock.mockResolvedValue({
      id: "panel-1",
      dashboardId: "dashboard-1",
      title: "Signups",
      type: "output",
      config: { outputId: "output-2", controls: [] },
      meta: defaultMeta,
      appearance: { background: "transparent", color: "inherit", transparency: 0 },
    });
    fetchPanelsMock.mockResolvedValue([]);

    const onClose = jest.fn();
    renderWithStore(
      <OutputPicker dashboardId="dashboard-1" currentDashboardPanels={[]} onClose={onClose} />,
      { dashboards: baseDashboardsState, panels: { items: [] }, pipelines: pipelinesState },
    );

    await waitFor(() => expect(screen.getByText("Signups")).toBeInTheDocument());

    const search = screen.getByRole("searchbox", { name: "Search outputs" });
    await act(async () => {
      fireEvent.keyDown(search.closest(".output-picker__inner")!, { key: "ArrowDown" });
    });
    await act(async () => {
      fireEvent.keyDown(search.closest(".output-picker__inner")!, { key: "Enter" });
    });

    await waitFor(() =>
      // HEL-946 Bug C(1): `placeOutput` now passes the Output's own name as
      // `title` so a newly-created panel doesn't fall back to "Untitled
      // Panel" — this was `undefined` before the fix.
      expect(createPanelMock).toHaveBeenCalledWith(
        "dashboard-1",
        "output",
        "Signups",
        "output-2",
        undefined,
      ),
    );
    await waitFor(() => expect(onClose).toHaveBeenCalled());
  });

  it("arrow keys move real virtual focus (listbox/option roles, aria-activedescendant, scroll-into-view) — HEL-909 CR1", async () => {
    listAllOutputsMock.mockResolvedValue([
      makeOutput({ id: "output-1", pipelineId: "pipe-1", name: "Throughput" }),
      makeOutput({ id: "output-2", pipelineId: "pipe-1", name: "Signups" }),
    ]);
    fetchPanelsMock.mockResolvedValue([]);

    renderWithStore(
      <OutputPicker dashboardId="dashboard-1" currentDashboardPanels={[]} onClose={jest.fn()} />,
      { dashboards: baseDashboardsState, panels: { items: [] }, pipelines: pipelinesState },
    );

    await waitFor(() => expect(screen.getByText("Signups")).toBeInTheDocument());

    // The results container is a real listbox, each card a real option with
    // a stable id — not just a class the arrow key paints.
    const listbox = screen.getByRole("listbox", { name: "Outputs" });
    const firstOption = screen.getByRole("option", { name: /Throughput/ });
    const secondOption = screen.getByRole("option", { name: /Signups/ });
    expect(listbox).toBeInTheDocument();
    expect(firstOption.id).toBeTruthy();
    expect(secondOption.id).toBeTruthy();
    expect(secondOption.id).not.toBe(firstOption.id);

    const scrollSpy = jest.fn();
    firstOption.scrollIntoView = scrollSpy;
    secondOption.scrollIntoView = scrollSpy;

    const search = screen.getByRole("searchbox", { name: "Search outputs" });
    // Focus never leaves the search input — DOM focus stays put while
    // aria-activedescendant tracks the logically-focused option.
    search.focus();
    expect(search).toHaveAttribute("aria-activedescendant", firstOption.id);

    await act(async () => {
      fireEvent.keyDown(search.closest(".output-picker__inner")!, { key: "ArrowDown" });
    });

    expect(document.activeElement).toBe(search);
    expect(search).toHaveAttribute("aria-activedescendant", secondOption.id);
    expect(secondOption).toHaveAttribute("aria-selected", "true");
    expect(firstOption).toHaveAttribute("aria-selected", "false");
    expect(scrollSpy).toHaveBeenCalledWith({ block: "nearest" });

    await act(async () => {
      fireEvent.keyDown(search.closest(".output-picker__inner")!, { key: "ArrowUp" });
    });
    expect(search).toHaveAttribute("aria-activedescendant", firstOption.id);
  });
});
