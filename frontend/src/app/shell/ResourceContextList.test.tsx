import { fireEvent, screen, waitFor, within } from "@testing-library/react";
import { Route, Routes } from "react-router-dom";

import * as folderService from "../../features/folders/services/resourceFolderService";
import { fetchPipelineScheduleList } from "../../features/pipelines/services/pipelineScheduleListService";
import { renderWithStore } from "../../test/renderWithStore";
import { ResourceContextList } from "./ResourceContextList";

jest.mock("../../features/folders/services/resourceFolderService");
jest.mock("../../features/pipelines/services/pipelineScheduleListService");

const folders = jest.mocked(folderService);
const schedules = jest.mocked(fetchPipelineScheduleList);

const finance = { id: "f-1", name: "Finance", collapsed: false, createdAt: "2026-01-01T00:00:00Z" };
const ops = { id: "f-2", name: "Ops", collapsed: false, createdAt: "2026-01-02T00:00:00Z" };

const pipelines = ["Alpha", "Bravo", "Charlie"].map((name, i) => ({
  id: `p-${i + 1}`,
  name,
  ownerId: "u",
  accessRole: "owner" as const,
  roots: [],
  lastRunStatus: null,
  lastRunAt: null,
  lastRunRowCount: null,
  updatedAt: "2026-05-01T00:00:00Z",
}));
const sources = ["Orders", "Users"].map((name, i) => ({
  id: `s-${i + 1}`,
  name,
  sourceType: "csv",
  config: {},
  createdAt: "",
  updatedAt: "",
}));

function renderList(
  kind: "pipelines" | "sources",
  assignments: { itemId: string; folderId: string }[] = [],
  path = `/${kind}`,
  folderList = [finance, ops],
) {
  folders.fetchResourceFolders.mockResolvedValue({ folders: folderList, assignments });
  return renderWithStore(
    <Routes>
      <Route path="/pipelines" element={<ResourceContextList kind={kind} />} />
      <Route path="/pipelines/:id" element={<ResourceContextList kind={kind} />} />
      <Route path="/sources" element={<ResourceContextList kind={kind} />} />
      <Route path="/sources/:id" element={<ResourceContextList kind={kind} />} />
    </Routes>,
    {
      pipelines: { status: "succeeded", items: pipelines },
      sources: { status: "succeeded", items: sources },
    } as never,
    path,
  );
}

function transfer() {
  const store: Record<string, string> = {};
  return {
    setData: (type: string, value: string) => {
      store[type] = value;
    },
    getData: (type: string) => store[type] ?? "",
    effectAllowed: "",
    dropEffect: "",
  };
}

describe("ResourceContextList (HEL-2035)", () => {
  beforeEach(() => {
    jest.resetAllMocks();
    schedules.mockResolvedValue({ items: [], sources: [] });
  });

  it("lists every pipeline, by folder then Unfiled, showing only names", async () => {
    renderList("pipelines", [{ itemId: "p-1", folderId: "f-1" }]);
    const group = await screen.findByRole("region", { name: "Folder Finance" });
    expect(within(group).getByRole("link", { name: "Alpha" })).toBeInTheDocument();
    const unfiled = screen.getByRole("region", { name: "Unfiled" });
    expect(within(unfiled).getByRole("link", { name: "Bravo" })).toBeInTheDocument();
    expect(within(unfiled).getByRole("link", { name: "Charlie" })).toBeInTheDocument();
    expect(screen.queryByText("Recent")).not.toBeInTheDocument();
    expect(screen.queryByText("Scheduled")).not.toBeInTheDocument();
  });

  it("shows a scheduled pipeline's next run on its row", async () => {
    schedules.mockResolvedValue({
      items: [
        {
          pipelineId: "p-2",
          pipelineName: "Bravo",
          nextRunAt: "2026-06-01T14:00:00Z",
        },
      ],
      sources: [],
    } as never);
    renderList("pipelines");
    await screen.findByRole("region", { name: "Folder Finance" });
    // The row re-mounts when the folders arrive, so it is looked up again on every attempt.
    await waitFor(() =>
      expect(
        within(screen.getByRole("link", { name: /Bravo/ }).closest("li") as HTMLElement).getByText(
          /^next /,
        ),
      ).toBeInTheDocument(),
    );
  });

  it("shows a source's soonest scheduled run with the pipeline running then", async () => {
    schedules.mockResolvedValue({
      items: [],
      sources: [
        {
          sourceId: "s-1",
          sourceName: "Orders",
          pipelineName: "Nightly load",
          nextRunAt: "2026-06-01T09:00:00Z",
        },
      ],
    } as never);
    renderList("sources");
    await waitFor(() => expect(screen.getByText(/Nightly load/)).toBeInTheDocument());
  });

  it("filters rows by name and hides folders it empties", async () => {
    renderList("pipelines", [{ itemId: "p-1", folderId: "f-1" }]);
    await screen.findByRole("region", { name: "Folder Finance" });
    fireEvent.change(screen.getByLabelText("Filter pipelines by name"), {
      target: { value: "brav" },
    });
    expect(screen.queryByRole("region", { name: "Folder Finance" })).not.toBeInTheDocument();
    expect(screen.getByRole("link", { name: "Bravo" })).toBeInTheDocument();
    expect(screen.queryByRole("link", { name: "Charlie" })).not.toBeInTheDocument();
  });

  it("moves a pipeline to a folder from its row menu, by keyboard-operable controls", async () => {
    folders.moveResourceToFolder.mockResolvedValue();
    renderList("pipelines");
    await screen.findByRole("region", { name: "Folder Finance" });
    fireEvent.click(screen.getByRole("button", { name: "Bravo actions" }));
    expect(screen.getAllByRole("menuitem")).toHaveLength(1);
    fireEvent.click(screen.getByRole("menuitem", { name: "Move to…" }));
    fireEvent.click(
      within(screen.getByRole("group", { name: "Move Bravo to folder" })).getByRole("button", {
        name: "Ops",
      }),
    );
    await waitFor(() =>
      expect(
        within(screen.getByRole("region", { name: "Folder Ops" })).getByRole("link", {
          name: "Bravo",
        }),
      ).toBeInTheDocument(),
    );
    expect(folders.moveResourceToFolder).toHaveBeenCalledWith("pipeline", "p-2", "f-2");
  });

  it("moves a source by dragging its row onto a folder", async () => {
    folders.moveResourceToFolder.mockResolvedValue();
    renderList("sources");
    await screen.findByRole("region", { name: "Folder Finance" });
    const row = screen.getByRole("link", { name: /Orders/ }).closest("li") as HTMLElement;
    expect(row).toHaveAttribute("draggable", "true");
    const dt = transfer();
    fireEvent.dragStart(row, { dataTransfer: dt });
    const target = screen.getByRole("region", { name: "Folder Ops" });
    fireEvent.dragOver(target, { dataTransfer: dt });
    fireEvent.drop(target, { dataTransfer: dt });
    await waitFor(() =>
      expect(folders.moveResourceToFolder).toHaveBeenCalledWith("source", "s-1", "f-2"),
    );
  });

  it("offers no Move to and no folder groups when the user has no folders", async () => {
    renderList("pipelines", [], "/pipelines", []);
    await screen.findByRole("link", { name: "Alpha" });
    expect(screen.queryByRole("button", { name: "Alpha actions" })).not.toBeInTheDocument();
    expect(screen.queryByRole("region", { name: "Unfiled" })).not.toBeInTheDocument();
  });

  it("reveals a collapsed folder once for the open item, and the toggle saves the collapse", async () => {
    folders.updateResourceFolder.mockResolvedValue({ ...finance, collapsed: false });
    renderList("pipelines", [{ itemId: "p-1", folderId: "f-1" }], "/pipelines/p-1", [
      { ...finance, collapsed: true },
      ops,
    ]);
    const group = await screen.findByRole("region", { name: "Folder Finance" });
    await waitFor(() => expect(within(group).getByRole("link", { name: "Alpha" })).toBeVisible());
    fireEvent.click(within(group).getByRole("button", { expanded: true }));
    expect(folders.updateResourceFolder).toHaveBeenCalledWith("pipeline", "f-1", {
      collapsed: true,
    });
  });

  it("puts a folder back and says so beside it when saving its collapse fails", async () => {
    folders.updateResourceFolder.mockRejectedValue(new Error("nope"));
    renderList("pipelines", [{ itemId: "p-1", folderId: "f-1" }]);
    const group = await screen.findByRole("region", { name: "Folder Finance" });
    fireEvent.click(within(group).getByRole("button", { expanded: true }));
    const after = screen.getByRole("region", { name: "Folder Finance" });
    expect(await within(after).findByText("Failed to save folder state.")).toBeInTheDocument();
    expect(within(after).getByRole("link", { name: "Alpha" })).toBeInTheDocument();
    expect(within(after).getByRole("button", { expanded: true })).toBeInTheDocument();
  });

  it("shows the View all link only on a detail page", async () => {
    renderList("pipelines");
    await screen.findByRole("link", { name: "Alpha" });
    expect(screen.queryByRole("link", { name: "View all pipelines" })).not.toBeInTheDocument();
  });

  it("shows the View all link while a detail page is open", async () => {
    renderList("pipelines", [], "/pipelines/p-1");
    expect(await screen.findByRole("link", { name: "View all pipelines" })).toBeInTheDocument();
  });

  it("creates a folder from the header", async () => {
    folders.createResourceFolder.mockResolvedValue({
      id: "f-9",
      name: "New one",
      collapsed: false,
      createdAt: "2026-01-03T00:00:00Z",
    });
    renderList("pipelines");
    await screen.findByRole("link", { name: "Alpha" });
    fireEvent.click(screen.getByRole("button", { name: "New folder" }));
    fireEvent.change(screen.getByLabelText("Folder name"), { target: { value: "New one" } });
    fireEvent.submit(screen.getByLabelText("Folder name").closest("form") as HTMLFormElement);
    expect(await screen.findByRole("region", { name: "Folder New one" })).toBeInTheDocument();
    expect(folders.createResourceFolder).toHaveBeenCalledWith("pipeline", "New one");
  });
});

// HEL-2077: a pipeline shared with the user is a row like any other, marked "Shared", with Move to and drag kept.
describe("ResourceContextList and shared pipelines (HEL-2077)", () => {
  beforeEach(() => {
    jest.resetAllMocks();
    schedules.mockResolvedValue({ items: [], sources: [] });
  });

  const sharedPipeline = {
    ...pipelines[0],
    id: "p-shared",
    name: "Theirs",
    ownerId: "other",
    accessRole: "viewer" as const,
  };

  function renderShared() {
    folders.fetchResourceFolders.mockResolvedValue({ folders: [finance], assignments: [] });
    return renderWithStore(
      <Routes>
        <Route path="/pipelines" element={<ResourceContextList kind="pipelines" />} />
      </Routes>,
      { pipelines: { status: "succeeded", items: [pipelines[0], sharedPipeline] } } as never,
      "/pipelines",
    );
  }

  it("marks the shared row with Shared in its name and visibly, and leaves an owned row unmarked", async () => {
    renderShared();
    await screen.findByRole("region", { name: "Folder Finance" });
    expect(screen.getByRole("link", { name: "Theirs (Shared)" })).toBeInTheDocument();
    expect(screen.getByRole("link", { name: "Alpha" })).toBeInTheDocument();
    expect(
      screen.getAllByText("Shared", { selector: ".dashboard-list__shared-badge" }),
    ).toHaveLength(1);
  });

  // HEL-2096: the next run of a shared pipeline comes from the same schedule list as an owned one, read-only.
  it("shows a shared pipeline's next run on its row, and no schedule write is reachable from it", async () => {
    schedules.mockResolvedValue({
      items: [
        {
          pipelineId: "p-shared",
          pipelineName: "Theirs",
          nextRunAt: "2026-06-01T14:00:00Z",
          accessRole: "viewer",
        },
      ],
      sources: [],
    } as never);
    renderShared();
    await screen.findByRole("region", { name: "Folder Finance" });
    await waitFor(() =>
      expect(
        within(
          screen.getByRole("link", { name: /^Theirs/ }).closest("li") as HTMLElement,
        ).getByText(/^next /),
      ).toBeInTheDocument(),
    );
    const row = screen.getByRole("link", { name: /^Theirs/ }).closest("li") as HTMLElement;
    // The only controls on the row: its link and the actions menu (Move to...); nothing names a schedule.
    expect(within(row).queryByRole("button", { name: /schedule/i })).not.toBeInTheDocument();
    fireEvent.click(screen.getByRole("button", { name: "Theirs actions" }));
    const items = screen.getAllByRole("menuitem").map((m) => m.textContent);
    expect(items.some((t) => /schedule/i.test(t ?? ""))).toBe(false);
    expect(schedules).toHaveBeenCalledTimes(1);
  });

  it("files the shared pipeline into the user's own folder from its row menu", async () => {
    folders.moveResourceToFolder.mockResolvedValue();
    renderShared();
    await screen.findByRole("region", { name: "Folder Finance" });
    fireEvent.click(screen.getByRole("button", { name: "Theirs actions" }));
    fireEvent.click(screen.getByRole("menuitem", { name: "Move to…" }));
    fireEvent.click(
      within(screen.getByRole("group", { name: "Move Theirs to folder" })).getByRole("button", {
        name: "Finance",
      }),
    );
    await waitFor(() =>
      expect(folders.moveResourceToFolder).toHaveBeenCalledWith("pipeline", "p-shared", "f-1"),
    );
  });
});
