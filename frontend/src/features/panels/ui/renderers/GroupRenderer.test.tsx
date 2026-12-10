import { screen } from "@testing-library/react";

import { renderWithStore } from "../../../../test/renderWithStore";
import { makeMarkdownPanel } from "../../../../test/panelFixtures";
import type { GroupPanel, Panel } from "../../types/panel";
import { GroupRenderer } from "./GroupRenderer";

const member = makeMarkdownPanel({ id: "a", dashboardId: "d1", title: "Alpha" });
const groupOf = (ids: string[]) =>
  ({
    ...makeMarkdownPanel({ id: "g", dashboardId: "d1", title: "Held" }),
    type: "group",
    config: { members: ids.map((panelId) => ({ panelId })), arrangement: "auto" },
  }) as unknown as GroupPanel;

describe("GroupRenderer (HEL-2028)", () => {
  it("lists the live members by title", () => {
    const group = groupOf(["a", "b"]);
    renderWithStore(<GroupRenderer panel={group} />, {
      panels: { items: [member, group] as Panel[] },
    });
    expect(screen.getByRole("list", { name: "Held members" })).toBeInTheDocument();
    expect(screen.getByText("Alpha")).toBeInTheDocument();
  });

  it("a group left with no live member shows an empty state, not a blank card", () => {
    const group = groupOf(["gone-1", "gone-2"]);
    renderWithStore(<GroupRenderer panel={group} />, { panels: { items: [group] as Panel[] } });
    expect(screen.getByText("This group is empty")).toBeInTheDocument();
    expect(screen.queryByRole("list")).toBeNull();
  });
});
