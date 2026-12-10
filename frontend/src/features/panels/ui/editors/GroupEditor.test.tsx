import { act, createRef } from "react";
import { fireEvent, screen } from "@testing-library/react";

import { renderWithStore } from "../../../../test/renderWithStore";
import { makeImagePanel, makeMarkdownPanel } from "../../../../test/panelFixtures";
import { updatePanelGroup as updatePanelGroupRequest } from "../../services/panelService";
import { setLayoutFlush } from "../../state/layoutFlushRegistry";
import type { GroupPanel, Panel } from "../../types/panel";
import { GroupEditor } from "./GroupEditor";
import type { PanelEditorHandle } from "./editorTypes";

jest.mock("../../services/panelService", () => ({ updatePanelGroup: jest.fn() }));

const request = updatePanelGroupRequest as jest.MockedFunction<typeof updatePanelGroupRequest>;
const a = makeImagePanel({ id: "a", dashboardId: "d1", title: "Hero shot" });
const b = makeMarkdownPanel({ id: "b", dashboardId: "d1", title: "Hero shot" });
const group = {
  ...makeMarkdownPanel({ id: "g", dashboardId: "d1", title: "Story" }),
  type: "group",
  config: { members: [{ panelId: "a" }, { panelId: "b" }], arrangement: "auto" },
} as unknown as GroupPanel;

function setup() {
  const ref = createRef<PanelEditorHandle>();
  const view = renderWithStore(
    <GroupEditor ref={ref} panel={group} onDirtyChange={() => undefined} />,
    { panels: { items: [a, b, group] as Panel[] } },
  );
  return { ref, ...view };
}

function chooseArrangement(label: string) {
  fireEvent.click(screen.getByRole("combobox", { name: "Group arrangement" }));
  fireEvent.click(screen.getByRole("option", { name: label }));
}

describe("GroupEditor (HEL-2028)", () => {
  afterEach(() => {
    setLayoutFlush(null);
    request.mockReset();
  });

  it("a hero warning from the save outlives the editor: it is also pushed as a toast", async () => {
    request.mockResolvedValue({ ...group, warnings: ["Group has no hero."] } as never);
    const { ref, store } = setup();
    chooseArrangement("Stack");
    await act(async () => {
      await ref.current?.save();
    });
    expect(screen.getByRole("status")).toHaveTextContent("Group has no hero.");
    const toasts = Object.values(
      store.getState().toasts.items ?? store.getState().toasts,
    ) as Array<{
      message?: string;
    }>;
    expect(JSON.stringify(toasts)).toContain("Group has no hero.");
  });

  it("a failed layout flush shows the message and sends no membership write", async () => {
    setLayoutFlush(() => Promise.resolve("failed"));
    const { ref } = setup();
    fireEvent.click(screen.getAllByRole("button", { name: "Remove Hero shot from the group" })[0]);
    let result: Awaited<ReturnType<PanelEditorHandle["save"]>> | undefined;
    await act(async () => {
      result = await ref.current?.save();
    });
    expect(request).not.toHaveBeenCalled();
    expect(result?.ok).toBe(false);
    expect(screen.getByText(/layout changes could not be saved/i)).toBeInTheDocument();
  });

  it("tells same-title panels apart by kind in the member list", () => {
    setup();
    expect(screen.getByText("Image")).toBeInTheDocument();
    expect(screen.getByText("Markdown")).toBeInTheDocument();
  });
});
