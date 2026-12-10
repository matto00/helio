// HEL-2031 D6: the detail modal's view-mode "Ask about this panel" button (the phone entry; harmless at every width), the
// provider-less (public viewer) case, and the `E` shortcut being confined to the modal's own dialog so a button of the ask
// sheet stacked above it cannot flip the modal to edit mode.
import { fireEvent, screen } from "@testing-library/react";
import type { ReactElement } from "react";

import { PanelAskProvider } from "../../../ask/PanelAskContext";
import { DashboardAccessProvider } from "../../../dashboards/state/dashboardAccessContext";
import type { DashboardAccessRole } from "../../../dashboards/types/dashboard";
import {
  getFilterCapabilities,
  getOutputById,
  getOutputRows,
  listOutputPanels,
} from "../../../pipelines/services/outputService";
import {
  makeDividerPanel,
  makeImagePanel,
  makeMarkdownPanel,
  makeOutputPanel,
  makeTextPanel,
} from "../../../../test/panelFixtures";
import { renderWithStore } from "../../../../test/renderWithStore";
import {
  fetchPublicOutputMeta,
  fetchPublicPanelRows,
} from "../../../dashboards/services/publicDashboardService";
import { PanelDetailModal } from "./PanelDetailModal";

jest.mock("../../../pipelines/services/outputService");
jest.mock("../../../dashboards/services/publicDashboardService");
jest.mock("../../services/panelService", () => ({ fetchPanels: jest.fn() }));

const outputPanel = makeOutputPanel({
  id: "p2",
  dashboardId: "d1",
  title: "Table",
  config: { outputId: "o1" },
});

function renderModal(role: DashboardAccessRole, ui: ReactElement, openPanelAsk?: jest.Mock) {
  HTMLDialogElement.prototype.showModal = jest.fn(function (this: HTMLDialogElement) {
    this.setAttribute("open", "");
  });
  HTMLDialogElement.prototype.close = jest.fn(function (this: HTMLDialogElement) {
    this.removeAttribute("open");
  });
  const body = (
    <DashboardAccessProvider role={role}>
      {openPanelAsk ? <PanelAskProvider openPanelAsk={openPanelAsk}>{ui}</PanelAskProvider> : ui}
    </DashboardAccessProvider>
  );
  return renderWithStore(body, {
    dashboards: { items: [{ id: "d1", name: "d1", accessRole: role }] },
  });
}

beforeEach(() => {
  jest.resetAllMocks();
  jest.mocked(getOutputById).mockResolvedValue({
    id: "o1",
    pipelineId: "pl",
    ownerId: "u",
    name: "o",
    kind: "table",
    config: {},
    schema: [],
    createdAt: "",
    updatedAt: "",
  });
  jest
    .mocked(getOutputRows)
    .mockResolvedValue({ items: [], total: 0, offset: 0, limit: 50, materialized: true });
  jest.mocked(listOutputPanels).mockResolvedValue([]);
  jest.mocked(getFilterCapabilities).mockResolvedValue({ columns: [] });
  jest
    .mocked(fetchPublicPanelRows)
    .mockResolvedValue({ items: [], total: 0, offset: 0, limit: 200 });
  jest
    .mocked(fetchPublicOutputMeta)
    .mockResolvedValue({ kind: "table", config: {}, schema: [], ownerId: null });
});

const askButton = () => screen.queryByRole("button", { name: "Ask about this panel" });

describe("PanelDetailModal Ask about this panel", () => {
  it("shows the button for a live Output panel in view mode, for a viewer too, and opens the ask without closing the modal", () => {
    const open = jest.fn();
    const onClose = jest.fn();
    renderModal("viewer", <PanelDetailModal panel={outputPanel} onClose={onClose} />, open);
    const button = askButton();
    expect(button).not.toBeNull();
    fireEvent.click(button as HTMLElement);
    expect(open).toHaveBeenCalledTimes(1);
    expect(open).toHaveBeenCalledWith({ dashboardId: "d1", panelId: "p2" });
    expect(onClose).not.toHaveBeenCalled();
    expect(screen.getByRole("dialog", { name: "Table settings" })).toBeInTheDocument();
  });

  it("shows no button for markdown, image, text or divider panels", () => {
    for (const panel of [
      makeMarkdownPanel({ id: "m", dashboardId: "d1" }),
      makeImagePanel({ id: "i", dashboardId: "d1" }),
      makeTextPanel({ id: "t", dashboardId: "d1" }),
      makeDividerPanel({ id: "v", dashboardId: "d1" }),
    ]) {
      const { unmount } = renderModal(
        "owner",
        <PanelDetailModal panel={panel} onClose={jest.fn()} />,
        jest.fn(),
      );
      expect(askButton()).toBeNull();
      unmount();
    }
  });

  it("shows no button in edit mode", () => {
    renderModal(
      "owner",
      <PanelDetailModal panel={outputPanel} onClose={jest.fn()} initialMode="edit" />,
      jest.fn(),
    );
    expect(askButton()).toBeNull();
  });

  it("shows no button without the provider (the public viewer)", () => {
    renderModal("viewer", <PanelDetailModal panel={outputPanel} onClose={jest.fn()} />);
    expect(askButton()).toBeNull();
  });
});

describe("PanelDetailModal E shortcut with an ask sheet stacked above", () => {
  function sheetButton(): HTMLElement {
    const sheet = document.createElement("dialog");
    sheet.setAttribute("open", "");
    const submit = document.createElement("button");
    submit.textContent = "Submit";
    sheet.appendChild(submit);
    document.body.appendChild(sheet);
    return submit;
  }

  it("an `e` keydown on a button of the ask sheet leaves the modal in view mode", () => {
    renderModal("owner", <PanelDetailModal panel={outputPanel} onClose={jest.fn()} />, jest.fn());
    fireEvent.keyDown(sheetButton(), { key: "e" });
    expect(screen.getByRole("button", { name: "Edit panel" })).toBeInTheDocument();
    expect(screen.queryByLabelText("Panel title")).toBeNull();
  });

  it("an `e` keydown inside the modal's own dialog still enters edit mode", () => {
    renderModal("owner", <PanelDetailModal panel={outputPanel} onClose={jest.fn()} />, jest.fn());
    fireEvent.keyDown(screen.getByRole("dialog", { name: "Table settings" }), { key: "e" });
    expect(screen.getByLabelText("Panel title")).toBeInTheDocument();
  });
});
