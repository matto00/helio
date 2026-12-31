import { fireEvent, screen, waitFor } from "@testing-library/react";

import { renderWithStore } from "../../../../test/renderWithStore";
import { SqlTab } from "./SqlTab";
import {
  inferSqlSource as inferSqlSourceService,
  testConnection as testConnectionService,
} from "../../services/dataSourceService";
import type { InferredField } from "../../types/dataSource";

const noop = () => {};

jest.mock("../../services/dataSourceService", () => ({
  ...jest.requireActual("../../services/dataSourceService"),
  inferSqlSource: jest.fn(),
  createSqlSource: jest.fn(),
  fetchSources: jest.fn(),
  testConnection: jest.fn(),
}));

const mockInferSqlSource = jest.mocked(inferSqlSourceService);
const mockTestConnection = jest.mocked(testConnectionService);

describe("SqlTab", () => {
  beforeEach(() => {
    jest.clearAllMocks();
  });

  it("defaults port to 5432 when PostgreSQL is selected", () => {
    renderWithStore(<SqlTab name="Test Source" onSave={noop} isSaving={false} />);
    const portInput = screen.getByLabelText("Port") as HTMLInputElement;
    expect(portInput.value).toBe("5432");
  });

  it("recommends a dedicated read-only, SELECT-only role and names the role guide", () => {
    renderWithStore(<SqlTab name="Test Source" onSave={noop} isSaving={false} />);
    const hint = screen.getByText(/dedicated read-only database role/i);
    expect(hint.textContent).toMatch(/SELECT grants only/);
    expect(hint.textContent).toMatch(/not a superuser/);
    expect(hint.textContent).toMatch(/no file-writing or server-program privileges/);
    expect(hint.textContent).toContain("docs/sql-source-roles.md");
    expect(hint.id).toBe("sql-role-hint");
    expect(screen.getByLabelText("Username")).toHaveAttribute("aria-describedby", "sql-role-hint");
    expect(screen.getByLabelText("Password")).toHaveAttribute("aria-describedby", "sql-role-hint");
  });

  it("changes port to 3306 when MySQL dialect is selected", () => {
    renderWithStore(<SqlTab name="Test Source" onSave={noop} isSaving={false} />);

    fireEvent.click(screen.getByRole("button", { name: "MySQL" }));

    const portInput = screen.getByLabelText("Port") as HTMLInputElement;
    expect(portInput.value).toBe("3306");
  });

  it("changes port back to 5432 when PostgreSQL dialect is selected after MySQL", () => {
    renderWithStore(<SqlTab name="Test Source" onSave={noop} isSaving={false} />);

    fireEvent.click(screen.getByRole("button", { name: "MySQL" }));
    fireEvent.click(screen.getByRole("button", { name: "PostgreSQL" }));

    const portInput = screen.getByLabelText("Port") as HTMLInputElement;
    expect(portInput.value).toBe("5432");
  });

  // ── Infer schema success (task 6.5; renamed from "Test connection" — HEL-480 design Decision 6) ──

  it("shows inferred fields on successful test connection", async () => {
    const fields: InferredField[] = [
      { name: "id", displayName: "Id", dataType: "integer", nullable: false },
      { name: "name", displayName: "Name", dataType: "string", nullable: true },
    ];
    mockInferSqlSource.mockResolvedValue(fields);

    const { container } = renderWithStore(
      <SqlTab name="Test Source" onSave={noop} isSaving={false} />,
    );

    fireEvent.click(screen.getByRole("button", { name: "Infer schema" }));

    await waitFor(() => {
      expect(screen.getByText(/Connection successful/i)).toBeInTheDocument();
    });

    expect(screen.getByText("id")).toBeInTheDocument();
    expect(screen.getByText("name")).toBeInTheDocument();
    expect(container.querySelector(".ui-data-grid")).toHaveClass("ui-data-grid--condensed");
  });

  // ── Infer schema failure (task 6.5; renamed from "Test connection" — HEL-480 design Decision 6) ──

  it("shows inline error on test connection failure", async () => {
    mockInferSqlSource.mockRejectedValue(
      new Error("Connection refused: could not connect to server"),
    );

    renderWithStore(<SqlTab name="Test Source" onSave={noop} isSaving={false} />);

    fireEvent.click(screen.getByRole("button", { name: "Infer schema" }));

    await waitFor(() => {
      expect(screen.getByRole("alert")).toBeInTheDocument();
    });

    expect(screen.getByRole("alert").textContent).toMatch(/Connection refused|Failed to connect/i);
  });

  it("renders a distinct 'Test connection' button alongside 'Infer schema'", () => {
    renderWithStore(<SqlTab name="Test Source" onSave={noop} isSaving={false} />);
    expect(screen.getByRole("button", { name: "Infer schema" })).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Test connection" })).toBeInTheDocument();
  });

  it("shows a success indicator on 'Test connection' without touching the schema preview or Create source gating", async () => {
    mockTestConnection.mockResolvedValue({ ok: true, error: null });

    renderWithStore(<SqlTab name="Test Source" onSave={noop} isSaving={false} />);

    fireEvent.click(screen.getByRole("button", { name: "Test connection" }));

    await waitFor(() => {
      expect(screen.getByText(/Connected/)).toBeInTheDocument();
    });

    // Independent of "Infer schema": no schema preview appears and "Create
    // source" stays disabled.
    expect(screen.queryByText(/Connection successful/i)).not.toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Create source" })).toBeDisabled();
    expect(mockInferSqlSource).not.toHaveBeenCalled();
  });

  it("shows an inline error on 'Test connection' failure, independent of 'Infer schema'", async () => {
    mockTestConnection.mockResolvedValue({ ok: false, error: "SQL connection failed" });

    renderWithStore(<SqlTab name="Test Source" onSave={noop} isSaving={false} />);

    fireEvent.click(screen.getByRole("button", { name: "Test connection" }));

    await waitFor(() => {
      expect(screen.getByText("SQL connection failed")).toBeInTheDocument();
    });
  });

  it("renders password field as type=password", () => {
    renderWithStore(<SqlTab name="Test Source" onSave={noop} isSaving={false} />);
    const passwordInput = screen.getByLabelText("Password") as HTMLInputElement;
    expect(passwordInput.type).toBe("password");
  });

  it("disables Create source button until test connection is run", () => {
    renderWithStore(<SqlTab name="Test Source" onSave={noop} isSaving={false} />);
    const createBtn = screen.getByRole("button", { name: "Create source" });
    expect(createBtn).toBeDisabled();
  });

  // HEL-2279: reading only new rows.
  const newRows = () => fireEvent.click(screen.getByRole("radio", { name: "Only new rows" }));
  const columnSelect = () =>
    screen.getByRole("combobox", { name: "Column that shows which rows are new" });
  const infer = async () => {
    fireEvent.click(screen.getByRole("button", { name: "Infer schema" }));
    await screen.findByText(/Connection successful/i);
  };

  it("reads all rows unless asked otherwise, and then sends no sync setting", async () => {
    mockInferSqlSource.mockResolvedValue([
      { name: "id", displayName: "Id", dataType: "integer", nullable: false },
    ]);
    const onSave = jest.fn();
    renderWithStore(<SqlTab name="Test Source" onSave={onSave} isSaving={false} />);
    expect(screen.getByRole("radio", { name: "All rows" })).toBeChecked();
    expect(screen.getByText("Each run reads the whole query again.")).toBeInTheDocument();
    expect(screen.queryByRole("combobox")).not.toBeInTheDocument();
    await infer();
    fireEvent.click(screen.getByRole("button", { name: "Create source" }));
    expect(onSave.mock.calls[0][1]).not.toHaveProperty("syncMode");
    expect(onSave.mock.calls[0][1]).not.toHaveProperty("cursorColumn");
  });

  it("says what reading only new rows does, with the UTC note for MySQL only", () => {
    renderWithStore(<SqlTab name="Test Source" onSave={noop} isSaving={false} />);
    newRows();
    expect(screen.getByText(/keeps them in Helio\./)).toBeInTheDocument();
    expect(screen.getByText(/Keeps the newest rows, up to 10,000/)).toBeInTheDocument();
    expect(screen.getByText(/A row saved later with an older value/)).toBeInTheDocument();
    expect(screen.getByText(/a date, a time stamp or a number that grows/)).toBeInTheDocument();
    expect(columnSelect()).toBeDisabled();
    expect(columnSelect()).toHaveTextContent("Infer the schema first");
    expect(screen.queryByText(/in UTC/)).not.toBeInTheDocument();
    fireEvent.click(screen.getByRole("button", { name: "MySQL" }));
    expect(screen.getByText(/Runs read the query in UTC/)).toBeInTheDocument();
  });

  it("asks for the column before creating, and sends it with the mode", async () => {
    mockInferSqlSource.mockResolvedValue([
      { name: "id", displayName: "Id", dataType: "integer", nullable: false },
    ]);
    const onSave = jest.fn();
    renderWithStore(<SqlTab name="Test Source" onSave={onSave} isSaving={false} />);
    newRows();
    await infer();
    expect(mockInferSqlSource.mock.calls[0][0]).not.toHaveProperty("syncMode");
    fireEvent.click(screen.getByRole("button", { name: "Create source" }));
    expect(onSave).not.toHaveBeenCalled();
    expect(screen.getByRole("alert")).toHaveTextContent(
      "Choose the column that shows which rows are new",
    );
    expect(columnSelect()).toHaveAttribute("aria-invalid", "true");
    fireEvent.click(columnSelect());
    fireEvent.click(screen.getByRole("option", { name: "id" }));
    fireEvent.click(screen.getByRole("button", { name: "Create source" }));
    expect(onSave.mock.calls[0][1]).toMatchObject({
      syncMode: "incremental",
      cursorColumn: "id",
    });
  });
});
