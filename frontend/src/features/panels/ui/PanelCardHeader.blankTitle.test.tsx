// HEL-2134: a panel whose stored title is blank (an earlier import stored them) still gets a heading and an actions
// button with a name, never a blank or odd one like " panel actions".
import { render, screen } from "@testing-library/react";

import { DashboardAccessProvider } from "../../dashboards/state/dashboardAccessContext";
import { makeOutputPanel } from "../../../test/panelFixtures";
import { PanelCardHeader } from "./PanelCardHeader";

const noop = jest.fn();

function renderHeader(title: string) {
  const panel = makeOutputPanel({
    id: "p1",
    dashboardId: "d1",
    title,
    config: { outputId: "o1" },
  });
  return render(
    <DashboardAccessProvider role="owner">
      <PanelCardHeader
        panel={panel}
        isEditingTitle={false}
        editingTitle=""
        editingTitleError={null}
        isConfirmingDelete={false}
        outputId="o1"
        refresh={noop}
        isRefreshing={false}
        isPending={() => false}
        chartInspectConfig={null}
        onCancelDelete={noop}
        handleConfirmDelete={noop}
        handleOpenFullscreen={noop}
        handleRename={noop}
        handleDetail={noop}
        handleDuplicate={noop}
        handleOpenInspectFromMenu={noop}
        handleRequestDelete={noop}
        handleTitleInputChange={noop}
        handleTitleKeyDown={noop}
        handleTitleBlur={noop}
        removed={false}
      />
    </DashboardAccessProvider>,
  );
}

describe("PanelCardHeader with a blank stored title", () => {
  it.each(["", "  "])("names the heading and the actions button for the title %j", (title) => {
    renderHeader(title);
    expect(screen.getByRole("heading", { name: "Untitled panel" })).toBeInTheDocument();
    expect(
      screen.getByRole("button", { name: "Untitled panel panel actions" }),
    ).toBeInTheDocument();
  });

  it("shows a stored default title as it is, not processed again", () => {
    renderHeader("Untitled Panel");
    expect(screen.getByRole("heading", { name: "Untitled Panel" })).toBeInTheDocument();
    expect(
      screen.getByRole("button", { name: "Untitled Panel panel actions" }),
    ).toBeInTheDocument();
  });
});
