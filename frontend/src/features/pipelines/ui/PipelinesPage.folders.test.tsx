import { fireEvent, screen, waitFor, within } from "@testing-library/react";

import { renderWithStore } from "../../../test/renderWithStore";
import * as folderService from "../../folders/services/resourceFolderService";
import { getPipelines } from "../services/pipelineService";
import { PipelinesPage } from "./PipelinesPage";

jest.mock("../services/pipelineService", () => ({
  getPipelines: jest.fn(),
  createPipeline: jest.fn(),
}));
jest.mock("../../folders/services/resourceFolderService");
jest.mock("../../sources/state/sourcesSlice", () => ({
  ...jest.requireActual("../../sources/state/sourcesSlice"),
  fetchSources: jest.fn(() => ({
    type: "sources/fetchSources/pending",
    unwrap: () => Promise.resolve([]),
  })),
}));

const service = jest.mocked(folderService);

const pipelines = [
  {
    id: "p-1",
    accessRole: "owner" as const,
    name: "Sales Pipeline",
    roots: [{ id: "r", dataSourceId: "ds-1", dataSourceName: "Sales API" }],
    lastRunStatus: null,
    lastRunAt: null,
    lastRunRowCount: null,
  },
];

describe("PipelinesPage folders (HEL-2035)", () => {
  beforeEach(() => {
    jest.resetAllMocks();
    jest.mocked(getPipelines).mockResolvedValue(pipelines);
    service.fetchResourceFolders.mockResolvedValue({ folders: [], assignments: [] });
  });

  it("creates a folder from the toolbar, after which rows can be filed into it", async () => {
    service.createResourceFolder.mockResolvedValue({
      id: "f-1",
      name: "Finance",
      collapsed: false,
      createdAt: "2026-01-01T00:00:00Z",
    });
    renderWithStore(<PipelinesPage />);
    await screen.findByRole("link", { name: "Sales Pipeline" });
    expect(screen.queryByRole("button", { name: "Move Sales Pipeline" })).not.toBeInTheDocument();

    fireEvent.click(screen.getByRole("button", { name: "New folder" }));
    fireEvent.change(screen.getByLabelText("Folder name"), { target: { value: "Finance" } });
    fireEvent.submit(screen.getByLabelText("Folder name").closest("form") as HTMLFormElement);

    const group = await screen.findByRole("rowgroup", { name: "Folder Finance" });
    expect(service.createResourceFolder).toHaveBeenCalledWith("pipeline", "Finance");
    expect(within(group).getAllByRole("row")).toHaveLength(1);
    await waitFor(() =>
      expect(screen.getByRole("button", { name: "Move Sales Pipeline" })).toBeInTheDocument(),
    );
  });

  it("shows a duplicate-name refusal and keeps the form open", async () => {
    service.createResourceFolder.mockRejectedValue(new Error("dup"));
    renderWithStore(<PipelinesPage />);
    await screen.findByRole("link", { name: "Sales Pipeline" });
    fireEvent.click(screen.getByRole("button", { name: "New folder" }));
    fireEvent.change(screen.getByLabelText("Folder name"), { target: { value: "Finance" } });
    fireEvent.submit(screen.getByLabelText("Folder name").closest("form") as HTMLFormElement);
    expect(await screen.findByText("Failed to create folder.")).toBeInTheDocument();
    expect(screen.getByLabelText("Folder name")).toBeInTheDocument();
  });
});
