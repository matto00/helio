// HEL-2134: a group member whose stored title is blank is listed as "Untitled panel", not as an empty item.
import { screen } from "@testing-library/react";

import { renderWithStore } from "../../../../test/renderWithStore";
import { makeMarkdownPanel } from "../../../../test/panelFixtures";
import type { GroupPanel, Panel } from "../../types/panel";
import { GroupRenderer } from "./GroupRenderer";

const group = {
  ...makeMarkdownPanel({ id: "g", dashboardId: "d1", title: "Held" }),
  type: "group",
  config: { members: [{ panelId: "a" }, { panelId: "b" }], arrangement: "auto" },
} as unknown as GroupPanel;

describe("GroupRenderer with blank member titles", () => {
  it("lists a blank and a whitespace-only member title as Untitled panel", () => {
    const blank = makeMarkdownPanel({ id: "a", dashboardId: "d1", title: "" });
    const spaces = makeMarkdownPanel({ id: "b", dashboardId: "d1", title: "   " });
    renderWithStore(<GroupRenderer panel={group} />, {
      panels: { items: [blank, spaces, group] as Panel[] },
    });
    const items = screen.getAllByRole("listitem").map((el) => el.textContent);
    expect(items).toEqual(["Untitled panel", "Untitled panel"]);
  });
});
