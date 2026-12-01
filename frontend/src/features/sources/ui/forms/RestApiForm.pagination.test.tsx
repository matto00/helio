// HEL-1899: the add-source REST form's paging section, driven through the real hook, the real
// shared Select/TextField/FormField and the real TestConnectionAffordance.

import { useEffect } from "react";

import { act, fireEvent, render, screen, waitFor, within } from "@testing-library/react";

import { testConnection as testConnectionRequest } from "../../services/dataSourceService";
import type { RestApiConfigBody } from "../../services/dataSourceService";
import { useRestSourceForm, type UseRestSourceFormReturn } from "../../hooks/useRestSourceForm";
import { RestApiForm } from "./RestApiForm";

jest.mock("./ConnectorSelectField", () => ({ ConnectorSelectField: () => null }));
jest.mock("../../services/dataSourceService", () => ({
  ...jest.requireActual("../../services/dataSourceService"),
  testConnection: jest.fn(),
}));

const mockTestConnection = jest.mocked(testConnectionRequest);

const connector = {
  id: "connector-1",
  ownerId: "user-1",
  name: "Test API",
  kind: "rest_api",
  baseUrl: "https://api.example.com",
  config: { authType: "none" as const },
  createdAt: "2026-01-01T00:00:00Z",
  updatedAt: "2026-01-01T00:00:00Z",
  dependentCount: 0,
  pending: false,
};

let latest: UseRestSourceFormReturn;

function Harness() {
  const form = useRestSourceForm();
  useEffect(() => {
    latest = form;
  });
  return <RestApiForm form={form} />;
}

function config(): RestApiConfigBody {
  return latest.buildRestSourceConfig();
}

async function chooseStyle(label: string) {
  fireEvent.click(screen.getByRole("combobox", { name: "Pagination style" }));
  fireEvent.click(await screen.findByRole("option", { name: label }));
}

function type(label: string, value: string) {
  fireEvent.change(screen.getByLabelText(label), { target: { value } });
}

describe("RestApiForm pagination section (HEL-1899)", () => {
  beforeEach(() => {
    jest.clearAllMocks();
    render(<Harness />);
  });

  it("is grouped as a labelled fieldset and defaults to no paging", () => {
    expect(screen.getByRole("group", { name: /pagination/i })).toBeInTheDocument();
    expect(screen.getByRole("combobox", { name: "Pagination style" })).toHaveTextContent("None");
    expect(screen.queryByLabelText("Max requests")).not.toBeInTheDocument();
    expect(config()).not.toHaveProperty("pagination");
  });

  it("sends a configured cursor style exactly, with max requests empty", async () => {
    await chooseStyle("Cursor");
    type("Cursor path", "meta.next");
    type("Cursor parameter", "after");
    expect(config().pagination).toStrictEqual({
      style: "cursor",
      cursorPath: "meta.next",
      cursorParam: "after",
    });
  });

  it.each([
    ["Link header", {}, { style: "link" }],
    [
      "Next URL in body",
      { "Next URL path": "paging.next" },
      { style: "next_url", nextUrlPath: "paging.next" },
    ],
    [
      "Page number",
      { "Page parameter": "p", "Start page": "0", "Page size parameter": "per", "Page size": "50" },
      { style: "page", pageParam: "p", startPage: 0, pageSizeParam: "per", pageSize: 50 },
    ],
    [
      "Offset and limit",
      { Limit: "25", "Offset parameter": "o", "Limit parameter": "l" },
      { style: "offset", offsetParam: "o", limitParam: "l", limit: 25 },
    ],
  ])("sets %s", async (label, inputs, wire) => {
    await chooseStyle(label);
    Object.entries(inputs).forEach(([l, v]) => type(l, v));
    expect(config().pagination).toStrictEqual(wire);
  });

  it("clearing back to None sends no pagination key and empties the fields", async () => {
    await chooseStyle("Offset and limit");
    type("Limit", "50");
    type("Max requests", "30");
    await chooseStyle("None");
    expect(config()).not.toHaveProperty("pagination");
    await chooseStyle("Link header");
    expect((screen.getByLabelText("Max requests") as HTMLInputElement).value).toBe("");
    expect(config().pagination).toStrictEqual({ style: "link" });
  });

  it("changing style drops the old style's parameters but keeps max requests", async () => {
    await chooseStyle("Offset and limit");
    type("Limit", "50");
    type("Max requests", "30");
    await chooseStyle("Link header");
    expect(config().pagination).toStrictEqual({ style: "link", maxRequests: 30 });
    expect(screen.queryByLabelText("Limit")).not.toBeInTheDocument();
  });

  it("shows only the chosen style's parameters", async () => {
    await chooseStyle("Cursor");
    expect(screen.getByLabelText("Cursor path")).toBeInTheDocument();
    expect(screen.queryByLabelText("Limit")).not.toBeInTheDocument();
    expect(screen.queryByLabelText("Next URL path")).not.toBeInTheDocument();
  });

  it("an invalid max requests blocks the connection test and shows a wired field error", async () => {
    act(() => latest.setConnector(connector));
    await chooseStyle("Link header");
    type("Max requests", "101");
    await waitFor(() =>
      expect(screen.getByRole("button", { name: "Test connection" })).toBeEnabled(),
    );
    fireEvent.click(screen.getByRole("button", { name: "Test connection" }));

    const input = await screen.findByLabelText("Max requests");
    await waitFor(() => expect(input).toHaveAttribute("aria-invalid", "true"));
    const alert = screen.getByRole("alert");
    expect(alert).toHaveTextContent(/1 to 100/);
    expect(input.getAttribute("aria-describedby")).toBe(alert.id);
    expect(mockTestConnection).not.toHaveBeenCalled();
  });

  it("a missing required parameter shows a required error on that field", async () => {
    act(() => latest.setConnector(connector));
    await chooseStyle("Offset and limit");
    await waitFor(() =>
      expect(screen.getByRole("button", { name: "Test connection" })).toBeEnabled(),
    );
    fireEvent.click(screen.getByRole("button", { name: "Test connection" }));
    const input = await screen.findByLabelText("Limit");
    await waitFor(() => expect(input).toHaveAttribute("aria-invalid", "true"));
    expect(
      within(input.closest(".ui-form-field") as HTMLElement).getByRole("alert"),
    ).toHaveTextContent(/required/i);
    expect(mockTestConnection).not.toHaveBeenCalled();
  });

  it("a valid config reaches the connection test with the pagination block", async () => {
    mockTestConnection.mockResolvedValue({ ok: true, error: null });
    act(() => {
      act(() => latest.setConnector(connector));
      latest.setEndpoint("/v1/x");
    });
    await chooseStyle("Link header");
    type("Max requests", "5");
    await waitFor(() =>
      expect(screen.getByRole("button", { name: "Test connection" })).toBeEnabled(),
    );
    fireEvent.click(screen.getByRole("button", { name: "Test connection" }));
    await waitFor(() => expect(mockTestConnection).toHaveBeenCalled());
    expect(mockTestConnection.mock.calls[0][1]).toMatchObject({
      pagination: { style: "link", maxRequests: 5 },
    });
  });
});
