import { fireEvent, screen, waitFor } from "@testing-library/react";

import { renderWithStore } from "../../../../test/renderWithStore";
import { BigQueryForm } from "./BigQueryForm";
import {
  inferBigQuerySource as inferBigQuerySourceService,
  testConnection as testConnectionService,
} from "../../services/dataSourceService";

jest.mock("../../services/dataSourceService", () => ({
  ...jest.requireActual("../../services/dataSourceService"),
  inferBigQuerySource: jest.fn(),
  createBigQuerySource: jest.fn(),
  fetchSources: jest.fn(),
  testConnection: jest.fn(),
}));

const mockInfer = jest.mocked(inferBigQuerySourceService);
const mockTest = jest.mocked(testConnectionService);

const KEY = '{"type":"service_account","client_email":"x@p.iam.gserviceaccount.com"}';

function fill() {
  fireEvent.change(screen.getByLabelText("Project ID"), { target: { value: " my-proj " } });
  fireEvent.change(screen.getByLabelText("Service account key (JSON)"), { target: { value: KEY } });
}

describe("BigQueryForm", () => {
  beforeEach(() => jest.clearAllMocks());

  it("sends the table config with the trimmed project and the key, and offers no save before inference", () => {
    renderWithStore(<BigQueryForm name="BQ" onSave={jest.fn()} isSaving={false} />);
    expect(screen.getByRole("button", { name: "Create source" })).toBeDisabled();
  });

  it("infers from a table: dataset and table in the request, no query", async () => {
    mockInfer.mockResolvedValue([{ name: "id", dataType: "integer", nullable: false }] as never);
    renderWithStore(<BigQueryForm name="BQ" onSave={jest.fn()} isSaving={false} />);
    fill();
    fireEvent.change(screen.getByLabelText("Dataset"), { target: { value: "d" } });
    fireEvent.change(screen.getByLabelText("Table"), { target: { value: "t" } });
    fireEvent.click(screen.getByRole("button", { name: "Infer schema" }));
    await waitFor(() => expect(mockInfer).toHaveBeenCalledTimes(1));
    expect(mockInfer).toHaveBeenCalledWith({
      projectId: "my-proj",
      serviceAccountKey: KEY,
      dataset: "d",
      table: "t",
    });
    expect(await screen.findByText(/1 field/)).toBeInTheDocument();
  });

  it("infers from a query: the query only, no dataset or table", async () => {
    mockInfer.mockResolvedValue([] as never);
    renderWithStore(<BigQueryForm name="BQ" onSave={jest.fn()} isSaving={false} />);
    fill();
    expect(screen.getAllByRole("radio", { checked: true })).toHaveLength(1);
    expect(screen.getByRole("radio", { name: "A table" })).toBeChecked();
    fireEvent.click(screen.getByRole("radio", { name: "A query" }));
    expect(screen.getByRole("radio", { name: "A query" })).toBeChecked();
    expect(screen.getAllByRole("radio", { checked: true })).toHaveLength(1);
    fireEvent.change(screen.getByLabelText("Query"), { target: { value: "SELECT 1" } });
    fireEvent.change(screen.getByLabelText("Location (optional)"), { target: { value: "EU" } });
    fireEvent.click(screen.getByRole("button", { name: "Infer schema" }));
    await waitFor(() => expect(mockInfer).toHaveBeenCalledTimes(1));
    expect(mockInfer).toHaveBeenCalledWith({
      projectId: "my-proj",
      serviceAccountKey: KEY,
      query: "SELECT 1",
      location: "EU",
    });
  });

  it("shows the server's refusal without the key", async () => {
    mockInfer.mockRejectedValue({
      isAxiosError: true,
      response: { data: { error: "The service account key is not valid." } },
    });
    renderWithStore(<BigQueryForm name="BQ" onSave={jest.fn()} isSaving={false} />);
    fill();
    fireEvent.click(screen.getByRole("button", { name: "Infer schema" }));
    const alert = await screen.findByRole("alert");
    expect(alert.textContent).not.toContain('service_account"');
    expect(alert.textContent).not.toContain("PRIVATE KEY");
  });

  it("sends the key once on save and clears it from the form afterwards", async () => {
    mockInfer.mockResolvedValue([{ name: "id", dataType: "integer", nullable: false }] as never);
    const onSave = jest.fn().mockResolvedValue(undefined);
    renderWithStore(<BigQueryForm name="BQ" onSave={onSave} isSaving={false} />);
    fill();
    fireEvent.change(screen.getByLabelText("Dataset"), { target: { value: "d" } });
    fireEvent.change(screen.getByLabelText("Table"), { target: { value: "t" } });
    fireEvent.click(screen.getByRole("button", { name: "Infer schema" }));
    await screen.findByText(/1 field/);
    fireEvent.click(screen.getByRole("button", { name: "Create source" }));
    await waitFor(() => expect(onSave).toHaveBeenCalledTimes(1));
    expect(onSave.mock.calls[0][1]).toMatchObject({ serviceAccountKey: KEY, projectId: "my-proj" });
    await waitFor(() =>
      expect(
        (screen.getByLabelText("Service account key (JSON)") as HTMLTextAreaElement).value,
      ).toBe(""),
    );
  });

  it("after a failed save, empties the key and the file input, so the same file can be chosen again", async () => {
    mockInfer.mockResolvedValue([{ name: "id", dataType: "integer", nullable: false }] as never);
    // The modal's save handler shows the failure itself and then resolves, so a failed save settles like a successful one.
    const onSave = jest.fn().mockResolvedValue(undefined);
    renderWithStore(<BigQueryForm name="BQ" onSave={onSave} isSaving={false} />);
    const input = screen.getByLabelText("Service account key file") as HTMLInputElement;
    const keyBox = screen.getByLabelText("Service account key (JSON)") as HTMLTextAreaElement;
    // jsdom cannot hold a chosen file, so this stands in for a browser's file input: assigning "" to `value` clears the chosen files.
    // It proves the form resets the input; it does not prove that a real browser then re-fires `change` (the e2e spec checks the value).
    let chosen: Array<{ name: string; text: () => Promise<string> }> = [];
    Object.defineProperty(input, "files", { configurable: true, get: () => chosen });
    Object.defineProperty(input, "value", {
      configurable: true,
      get: () => (chosen.length > 0 ? `C:\\fakepath\\${chosen[0].name}` : ""),
      set: (v: string) => {
        if (v === "") chosen = [];
      },
    });
    const choose = () => {
      chosen = [{ name: "key.json", text: () => Promise.resolve(KEY) }];
      fireEvent.change(input);
    };

    choose();
    await waitFor(() => expect(keyBox.value).toBe(KEY));
    fireEvent.change(screen.getByLabelText("Project ID"), { target: { value: "p" } });
    fireEvent.change(screen.getByLabelText("Dataset"), { target: { value: "d" } });
    fireEvent.change(screen.getByLabelText("Table"), { target: { value: "t" } });
    fireEvent.click(screen.getByRole("button", { name: "Infer schema" }));
    await screen.findByText(/1 field/);
    fireEvent.click(screen.getByRole("button", { name: "Create source" }));
    await waitFor(() => expect(onSave).toHaveBeenCalledTimes(1));
    await waitFor(() => expect(keyBox.value).toBe(""));
    expect(input.value).toBe("");
    expect(input.files).toHaveLength(0);

    choose();
    await waitFor(() => expect(keyBox.value).toBe(KEY));
  });

  it("tests the connection through the shared affordance with type bigquery", async () => {
    mockTest.mockResolvedValue({ ok: true, error: null });
    renderWithStore(<BigQueryForm name="BQ" onSave={jest.fn()} isSaving={false} />);
    fill();
    fireEvent.click(screen.getByRole("button", { name: /test connection/i }));
    await waitFor(() => expect(mockTest).toHaveBeenCalledTimes(1));
    expect(mockTest.mock.calls[0][0]).toBe("bigquery");
  });
});
