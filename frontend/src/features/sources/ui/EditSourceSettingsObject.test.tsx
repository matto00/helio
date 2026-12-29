// HEL-2316: editing a saved Cloud Storage or S3 source on the source page, through the real panel, hook, controls and store.
// Only the network is mocked.

import { AxiosError, type AxiosResponse } from "axios";
import { act, fireEvent, screen, waitFor } from "@testing-library/react";

import { renderWithStore } from "../../../test/renderWithStore";
import { fetchRestPreview, fetchSourceSample, updateSource } from "../services/dataSourceService";
import { patchSourceConfig } from "../services/sourceConfigEditService";
import { fetchSourceSample as keepSample } from "../state/sourceSamplesSlice";
import { sample } from "../test/sampleFixtures";
import type { DataSource, GcsSource, S3Source, SourceReferenceSummary } from "../types/dataSource";
import { SourceDetailPanel } from "./SourceDetailPanel";

jest.mock("../services/sourceConfigEditService", () => ({ patchSourceConfig: jest.fn() }));
jest.mock("../../connectors/services/connectorEntityService", () => ({
  fetchConnectors: jest.fn().mockResolvedValue([]),
}));
jest.mock("../services/dataSourceService", () => ({
  fetchSources: jest.fn().mockResolvedValue([]),
  fetchSourceReferences: jest.fn().mockResolvedValue([]),
  fetchCsvPreview: jest.fn(),
  fetchRestPreview: jest.fn(),
  fetchSourceSample: jest.fn(),
  refreshSource: jest.fn(),
  deleteSource: jest.fn(),
  updateSource: jest.fn(),
}));

const patchMock = jest.mocked(patchSourceConfig);
const previewMock = jest.mocked(fetchRestPreview);

const base = {
  createdAt: "2026-05-01T00:00:00Z",
  updatedAt: "2026-05-01T00:00:00Z",
  inferredSchema: [],
};
const object = { bucket: "my-bucket", objectKey: "exports/a.csv", rowCap: 100 };

const gcs = {
  ...base,
  id: "src-gcs",
  name: "Orders bucket",
  type: "gcs",
  config: {
    ...object,
    clientEmail: "sa@my-project.iam.gserviceaccount.com",
    hasServiceAccountKey: true,
  },
} as GcsSource;

const s3 = {
  ...base,
  id: "src-s3",
  name: "Daily export",
  type: "s3",
  config: {
    ...object,
    region: "eu-west-1",
    endpoint: "https://minio.example.com",
    hasAccessKey: true,
  },
} as S3Source;

const newest = {
  ...s3,
  config: { ...s3.config, objectKey: "exports/", objectMatch: "prefix", refreshMode: "newest" },
} as S3Source;

const sql = {
  ...base,
  id: "src-sql",
  name: "Warehouse",
  type: "sql",
  config: { dialect: "postgresql", host: "db", port: 5432, database: "d", user: "u", query: "q" },
} as unknown as DataSource;

const rest = {
  ...base,
  id: "src-rest",
  name: "Orders API",
  type: "rest_api",
  config: { connectorId: "c", endpoint: "/rows", method: "GET" },
} as unknown as DataSource;

function references(sourceId: string): Record<string, SourceReferenceSummary> {
  return {
    [sourceId]: {
      sourceId,
      pipelines: [{ id: "p1", name: "P", references: ["root"] }],
      panels: [],
      hiddenPipelineCount: 1,
      hiddenPanelCount: 0,
    },
  };
}

function show(source: DataSource) {
  return renderWithStore(<SourceDetailPanel source={source} />, {
    sources: { references: references(source.id), referencesStatus: "succeeded" },
  });
}

const open = () => fireEvent.click(screen.getByRole("button", { name: "Edit settings" }));
const save = () => fireEvent.click(screen.getByRole("button", { name: "Save settings" }));
const confirm = () => fireEvent.click(screen.getByRole("button", { name: "Save and re-read" }));
const type = (label: string | RegExp, value: string) =>
  fireEvent.change(screen.getByLabelText(label), { target: { value } });
const choose = (label: string, option: string) => {
  fireEvent.click(screen.getByRole("combobox", { name: label }));
  fireEvent.click(screen.getByRole("option", { name: option }));
};
const saved = (source: DataSource, extra: object = {}) => ({ source, ...extra });
const refusal = (message: string) =>
  new AxiosError("bad", "ERR_BAD_REQUEST", undefined, undefined, {
    status: 400,
    data: { message },
  } as AxiosResponse);

beforeEach(() => {
  jest.clearAllMocks();
  patchMock.mockReset();
});

describe.each([
  ["gcs", gcs, ["my-bucket", "sa@my-project.iam.gserviceaccount.com"]],
  ["s3", s3, ["my-bucket", "eu-west-1", "https://minio.example.com", "Stored"]],
])("editing a %s source", (_, source, fixed) => {
  it("prefills the settings and shows the fixed ones with the reason, not as inputs", () => {
    show(source);
    open();
    expect(screen.getByLabelText("Object path")).toHaveValue("exports/a.csv");
    expect(screen.getByLabelText("Row cap")).toHaveValue("100");
    for (const value of fixed) expect(screen.getByText(value)).toBeInTheDocument();
    expect(
      screen.getByText(
        "Fixed when the source is created, because they decide where the stored key is used. To change one, create a new source.",
      ),
    ).toBeInTheDocument();
    expect(
      screen.getByText("Another path reads other files in the same bucket with the stored key."),
    ).toBeInTheDocument();
    for (const value of fixed) expect(screen.queryByDisplayValue(value)).not.toBeInTheDocument();
  });

  it("sends only a changed row cap, after naming the pipelines that read the source", async () => {
    patchMock.mockResolvedValue(saved(source));
    show(source);
    open();
    type("Row cap", "200");
    save();
    expect(patchMock).not.toHaveBeenCalled();
    expect(screen.getByText(/2 pipelines read this source/)).toBeInTheDocument();
    confirm();
    await waitFor(() => expect(patchMock).toHaveBeenCalledWith(source.id, { rowCap: 200 }));
    await waitFor(() =>
      expect(screen.queryByRole("region", { name: "Edit settings" })).not.toBeInTheDocument(),
    );
  });

  it("keeps the form open on a failed read, and shows the row cap notice of a good one", async () => {
    patchMock.mockResolvedValueOnce(saved(source, { fetchError: "The object was not found" }));
    show(source);
    open();
    type("Object path", "nowhere.csv");
    save();
    confirm();
    expect(
      await screen.findByText("Saved, but the source could not be read: The object was not found"),
    ).toBeInTheDocument();
    expect(patchMock).toHaveBeenCalledWith(source.id, { objectKey: "nowhere.csv" });
    patchMock.mockResolvedValueOnce(saved(source, { rowCapNotice: "Only the first 5 rows." }));
    type("Row cap", "5");
    save();
    confirm();
    await waitFor(() => expect(patchMock).toHaveBeenLastCalledWith(source.id, { rowCap: 5 }));
    await waitFor(() =>
      expect(screen.queryByRole("region", { name: "Edit settings" })).not.toBeInTheDocument(),
    );
  });
});

describe("choosing one file on a newest prefix source", () => {
  it("clears the match and the mode and sets the path, and nothing else", async () => {
    patchMock.mockResolvedValue(saved(newest));
    show(newest);
    open();
    choose("Files to read", "One file");
    type("Object path", "exports/a.csv");
    save();
    confirm();
    await waitFor(() =>
      expect(patchMock).toHaveBeenCalledWith(newest.id, {
        objectMatch: null,
        refreshMode: null,
        objectKey: "exports/a.csv",
      }),
    );
  });
});

/** Changes one setting and saves it, confirming the re-read where the form asks. */
async function editAndSave(change: () => void) {
  open();
  // A REST form shows no controls, and Save waits, until the connector list is in.
  await waitFor(() => expect(screen.getByRole("button", { name: "Save settings" })).toBeEnabled());
  change();
  save();
  const reread = screen.queryByRole("button", { name: "Save and re-read" });
  if (reread) fireEvent.click(reread);
  await waitFor(() => expect(patchMock).toHaveBeenCalled());
  await act(async () => {});
}

describe.each([
  ["gcs", gcs, () => type("Row cap", "7")],
  ["s3", s3, () => type("Object path", "b.csv")],
  ["sql", sql, () => type("Row cap", "7")],
  ["rest_api", rest, () => type("Row cap", "7")],
])("the pipeline editor's kept sample of a %s source", (_, source, change) => {
  const samples = async () => {
    const { store } = show(source);
    jest.mocked(fetchSourceSample).mockResolvedValue(sample());
    await act(async () => {
      await store.dispatch(keepSample({ sourceId: source.id }));
    });
    return () => store.getState().sourceSamples.entries[source.id];
  };

  it("is dropped by a saved edit and kept by a refused one", async () => {
    patchMock.mockRejectedValueOnce(refusal("refused here")).mockResolvedValue(saved(source));
    const kept = await samples();
    await editAndSave(change);
    expect(kept()).toBeDefined();
    save();
    const reread = screen.queryByRole("button", { name: "Save and re-read" });
    if (reread) fireEvent.click(reread);
    await waitFor(() => expect(kept()).toBeUndefined());
  });
});

// A SQL source has no preview on this page.
describe.each([
  ["gcs", gcs, () => type("Row cap", "7")],
  ["s3", s3, () => type("Object path", "b.csv")],
  ["rest_api", rest, () => type("Row cap", "7")],
])("the %s page's preview after an edit", (_, source, change) => {
  const oldRows = { rows: [{ old_column: "1" }] };
  const column = () => screen.queryByRole("columnheader", { name: /old_column/ });
  const previewButton = () => screen.getByRole("button", { name: /^(Preview|Reload|Loading…)$/ });

  it.each([{}, { fetchError: "no" }])("drops the old rows (%j)", async (extra) => {
    previewMock.mockResolvedValue(oldRows);
    patchMock.mockResolvedValue(saved(source, extra));
    show(source);
    fireEvent.click(previewButton());
    await screen.findByRole("columnheader", { name: /old_column/ });
    await editAndSave(change);
    expect(column()).not.toBeInTheDocument();
    expect(previewButton()).toHaveTextContent("Preview");
  });

  it("drops an answer still on its way", async () => {
    let answer: (v: typeof oldRows) => void = () => {};
    previewMock.mockReturnValue(new Promise((r) => (answer = r)));
    patchMock.mockResolvedValue(saved(source));
    show(source);
    fireEvent.click(previewButton());
    await editAndSave(change);
    await act(async () => answer(oldRows));
    expect(column()).not.toBeInTheDocument();
    expect(previewButton()).toBeEnabled();
  });

  it("keeps the rows when the edit is refused", async () => {
    previewMock.mockResolvedValue(oldRows);
    patchMock.mockRejectedValue(refusal("refused here"));
    show(source);
    fireEvent.click(previewButton());
    await screen.findByRole("columnheader", { name: /old_column/ });
    await editAndSave(change);
    expect(await screen.findByText("refused here")).toBeInTheDocument();
    expect(column()).toBeInTheDocument();
  });
});

describe("a rename", () => {
  it("keeps the preview", async () => {
    previewMock.mockResolvedValue({ rows: [{ old_column: "1" }] });
    jest.mocked(updateSource).mockResolvedValue({ ...s3, name: "Renamed" });
    show(s3);
    fireEvent.click(screen.getByRole("button", { name: "Preview" }));
    await screen.findByRole("columnheader", { name: /old_column/ });
    fireEvent.click(screen.getByRole("button", { name: `Rename ${s3.name}` }));
    const input = screen.getByRole("textbox", { name: `Rename ${s3.name}` });
    fireEvent.change(input, { target: { value: "Renamed" } });
    await act(async () => {
      fireEvent.keyDown(input, { key: "Enter" });
    });
    expect(screen.getByRole("columnheader", { name: /old_column/ })).toBeInTheDocument();
  });
});
