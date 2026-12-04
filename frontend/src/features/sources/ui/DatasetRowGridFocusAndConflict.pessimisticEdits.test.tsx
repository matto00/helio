import { act, fireEvent, screen, waitFor } from "@testing-library/react";
import { renderWithStore } from "../../../test/renderWithStore";
import { DatasetRowGrid } from "./DatasetRowGrid";
import {
  fetchDatasetSchema as fetchDatasetSchemaRequest,
  fetchSourceRows as fetchSourceRowsRequest,
  patchSourceRow as patchSourceRowRequest,
} from "../services/dataSourceService";
import { sourceId, schema, onePage } from "../test/DatasetRowGridFocusAndConflictFixtures";

jest.mock("../services/dataSourceService", () =>
  require("../test/DatasetRowGridFocusAndConflictMockFactories").dataSourceServiceMock(),
);

const fetchDatasetSchemaMock = jest.mocked(fetchDatasetSchemaRequest);
const fetchSourceRowsMock = jest.mocked(fetchSourceRowsRequest);
const patchSourceRowMock = jest.mocked(patchSourceRowRequest);

beforeEach(() => jest.resetAllMocks());

describe("DatasetRowGrid pessimistic edits (amended design.md Decision 4, skeptic-final-1.md CR6)", () => {
  it("shows a pending indicator while a patch is in flight, and a failure leaves the displayed value unchanged", async () => {
    fetchDatasetSchemaMock.mockResolvedValue(schema);
    fetchSourceRowsMock.mockResolvedValue(
      onePage([{ id: "r0", seq: 0, updatedAt: "2026-01-01T00:00:00Z", data: ["original"] }]),
    );
    let rejectPatch!: (err: unknown) => void;
    patchSourceRowMock.mockReturnValueOnce(
      new Promise((_resolve, reject) => {
        rejectPatch = reject;
      }),
    );

    renderWithStore(<DatasetRowGrid sourceId={sourceId} />);
    const cell = await screen.findByText("original");
    fireEvent.click(cell);
    fireEvent.keyDown(screen.getByRole("grid"), { key: "Enter" });
    const editor = screen.getByDisplayValue("original");
    fireEvent.change(editor, { target: { value: "changed" } });
    fireEvent.keyDown(editor, { key: "Enter" });

    // Pessimistic: the DISPLAYED value is still the original while the request is in flight.
    expect(screen.getByText("original")).toBeInTheDocument();
    expect(screen.queryByText("changed")).not.toBeInTheDocument();
    expect(await screen.findByText("Saving…")).toBeInTheDocument();

    await act(async () => {
      rejectPatch({
        isAxiosError: true,
        response: {
          status: 400,
          data: { message: "row 0: field 'name' — expected string, got integer" },
        },
      });
      await Promise.resolve();
    });

    await waitFor(() => expect(screen.queryByText("Saving…")).not.toBeInTheDocument());
    expect(screen.getByText("original")).toBeInTheDocument();
    expect(screen.queryByText("changed")).not.toBeInTheDocument();
  });
});
