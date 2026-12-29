// HEL-587: Preview of a `gcs` or `s3` source in the detail panel, and the line naming the file a newest source read.

import { act, fireEvent, screen, within } from "@testing-library/react";

import { fetchRestPreview } from "../services/dataSourceService";
import { renderWithStore } from "../../../test/renderWithStore";
import { SourceDetailPanel } from "./SourceDetailPanel";
import type { DataSource } from "../types/dataSource";

jest.mock("../services/dataSourceService", () => ({
  fetchCsvPreview: jest.fn(),
  fetchRestPreview: jest.fn(),
  refreshSource: jest.fn(),
  deleteSource: jest.fn(),
  updateSource: jest.fn(),
}));

const previewMock = jest.mocked(fetchRestPreview);

const base = {
  createdAt: "2026-05-01T00:00:00Z",
  updatedAt: "2026-05-01T00:00:00Z",
  inferredSchema: [],
};

const s3Newest = {
  ...base,
  id: "src-s3",
  name: "Daily export",
  type: "s3",
  config: {
    bucket: "my-bucket",
    objectKey: "exports/",
    objectMatch: "prefix",
    refreshMode: "newest",
    region: "eu-west-1",
    hasAccessKey: true,
  },
} as DataSource;

const gcsNewest = {
  ...base,
  id: "src-gcs",
  name: "Orders bucket",
  type: "gcs",
  config: {
    bucket: "my-bucket",
    objectKey: "exports/",
    objectMatch: "prefix",
    refreshMode: "newest",
    clientEmail: "sa@my-project.iam.gserviceaccount.com",
    hasServiceAccountKey: true,
  },
} as DataSource;

const writtenAt = "2026-12-24T06:00:00Z";
const answer = {
  rows: [{ id: "1" }],
  newestObject: { key: "exports/2026-12-24.csv", writtenAt },
};
const line = `Read exports/2026-12-24.csv, written ${new Date(writtenAt).toLocaleString()}. The next run picks the newest file again.`;

const preview = () => fireEvent.click(screen.getByRole("button", { name: "Preview" }));

beforeEach(() => jest.clearAllMocks());

describe.each([
  ["s3", s3Newest],
  ["gcs", gcsNewest],
])("previewing a newest %s source", (_, source) => {
  it("shows the rows and the file they came from", async () => {
    previewMock.mockResolvedValue(answer);
    renderWithStore(<SourceDetailPanel source={source} />);
    preview();
    expect(await screen.findByText(line)).toBeInTheDocument();
    expect(previewMock).toHaveBeenCalledWith(source.id);
    expect(screen.getByRole("columnheader", { name: /id/ })).toBeInTheDocument();
    expect(screen.queryByText(/Preview is not supported/)).not.toBeInTheDocument();
  });
});

describe("the preview's column order", () => {
  it("is the schema's, with a column the saved schema lacks after it", async () => {
    const names = ["Zip", "a10", "a2", "address.city", "address.zip", "age", "id"];
    const source = {
      ...s3Newest,
      inferredSchema: names.map((name) => ({
        name,
        displayName: name,
        dataType: "string",
        nullable: true,
      })),
    } as DataSource;
    previewMock.mockResolvedValue({
      rows: [
        { id: "1", age: "30", a2: "x", "address.city": "Oslo", zeta: "n", Extra: "n" },
        { a10: "y", "address.zip": "0150", Zip: "z" },
      ],
    });
    renderWithStore(<SourceDetailPanel source={source} />);
    preview();
    const section = within(screen.getByRole("region", { name: "Preview" }));
    // The loading skeleton has column headers too, so wait for one of the data's.
    await section.findByRole("columnheader", { name: /Zip/ });
    const headers = section.getAllByRole("columnheader");
    expect(headers.map((h) => h.textContent)).toEqual([...names, "Extra", "zeta"]);
  });
});

describe("the newest file line", () => {
  it("is absent for a preview that names no file", async () => {
    previewMock.mockResolvedValue({ rows: [{ id: "1" }] });
    renderWithStore(<SourceDetailPanel source={s3Newest} />);
    preview();
    await screen.findByRole("columnheader", { name: /id/ });
    expect(screen.queryByText(/The next run picks/)).not.toBeInTheDocument();
  });

  it("is cleared with the rows when a reload fails", async () => {
    previewMock.mockResolvedValueOnce(answer).mockRejectedValueOnce(new Error("nope"));
    renderWithStore(<SourceDetailPanel source={s3Newest} />);
    preview();
    await screen.findByText(line);
    fireEvent.click(screen.getByRole("button", { name: "Reload" }));
    await screen.findByRole("alert");
    expect(screen.queryByText(line)).not.toBeInTheDocument();
    expect(screen.queryByRole("columnheader", { name: /id/ })).not.toBeInTheDocument();
  });

  it("is cleared with the rows when another source is shown", async () => {
    previewMock.mockResolvedValue(answer);
    const { rerender } = renderWithStore(<SourceDetailPanel source={s3Newest} />);
    preview();
    await screen.findByText(line);
    rerender(<SourceDetailPanel source={gcsNewest} />);
    expect(screen.queryByText(line)).not.toBeInTheDocument();
    expect(screen.queryByRole("columnheader", { name: /id/ })).not.toBeInTheDocument();
  });

  it("ignores an answer for a source that is no longer shown", async () => {
    let resolve: (value: typeof answer) => void = () => undefined;
    previewMock.mockReturnValue(new Promise((r) => (resolve = r)));
    const { rerender } = renderWithStore(<SourceDetailPanel source={s3Newest} />);
    preview();
    rerender(<SourceDetailPanel source={gcsNewest} />);
    await act(async () => resolve(answer));
    expect(screen.queryByText(line)).not.toBeInTheDocument();
    expect(screen.queryByRole("columnheader", { name: /id/ })).not.toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Preview" })).toBeEnabled();
  });
});
