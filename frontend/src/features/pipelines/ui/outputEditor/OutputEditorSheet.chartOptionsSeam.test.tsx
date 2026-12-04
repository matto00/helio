// HEL-1951 seam test, frontend half. `shared-test-fixtures/chart-options/editor-full.json` is the `chartOptions` the
// Output editor writes with every option set; the backend `OutputChartOptionsStoredRowsSpec` posts the same file to the
// real create route, and `ChartOptionsRulesSpec` checks `enums.json` against the server's rules. Nothing here seeds the
// editor from the fixture: every option is set through the real controls with user events and the config the editor
// saves is compared to the fixture, so a new or renamed option fails this seam instead of the server.

import { readFileSync } from "node:fs";
import { resolve } from "node:path";

import { configureStore } from "@reduxjs/toolkit";
import { act, fireEvent, render, screen, waitFor, within } from "@testing-library/react";
import Ajv2020 from "ajv/dist/2020";
import { Provider } from "react-redux";
import { MemoryRouter } from "react-router-dom";

import { httpClient } from "../../../../services/httpClient";
import { outputsReducer } from "../../state/outputsSlice";
import { OutputEditorSheet } from "./OutputEditorSheet";
import type { Output } from "../../types/output";

jest.mock("../../../../services/httpClient", () => ({
  httpClient: { get: jest.fn(), post: jest.fn(), patch: jest.fn(), delete: jest.fn() },
}));
const http = jest.mocked(httpClient);

const ROOT = resolve(__dirname, "../../../../../../");
const readJson = (file: string) =>
  JSON.parse(readFileSync(resolve(ROOT, file), "utf8")) as Record<string, unknown>;
const fixture = readJson("shared-test-fixtures/chart-options/editor-full.json");
const enums = readJson("shared-test-fixtures/chart-options/enums.json") as Record<string, string[]>;

const COLUMNS = ["day", "amount", "team"];

beforeEach(() => {
  HTMLDialogElement.prototype.showModal = jest.fn(function (this: HTMLDialogElement) {
    this.setAttribute("open", "");
  });
  HTMLDialogElement.prototype.close = jest.fn(function (this: HTMLDialogElement) {
    this.removeAttribute("open");
  });
  jest.clearAllMocks();
  http.get.mockImplementation((url: string) =>
    url.endsWith("/panels")
      ? Promise.resolve({ data: [] })
      : Promise.resolve({
          data: {
            columns: COLUMNS.map((name) => ({
              name,
              dataType: name === "amount" ? "integer" : "string",
              nullable: false,
            })),
            capabilities: {
              chart: {
                bindable: true,
                requiredSlots: ["xAxis", "yAxis"],
                optionalSlots: ["series", "annotation"],
                eligibleColumns: { xAxis: COLUMNS, series: COLUMNS, yAxis: ["amount"] },
              },
            },
            rows: [],
            rowCount: 0,
            stepRowCounts: {},
            sourceRowCount: 0,
            blocked: false,
            sourceTruncated: false,
            truncatedReads: [],
          },
        }),
  );
  http.patch.mockResolvedValue({
    data: { id: "o-1", pipelineId: "p-1", kind: "chart", name: "n", config: {}, schema: [] },
  });
});

function chartOutput(config: Record<string, unknown>): Output {
  return {
    id: "o-1",
    pipelineId: "p-1",
    nodeStepId: "step-1",
    ownerId: "u-1",
    name: "CI",
    kind: "chart",
    config,
    schema: [],
    createdAt: "2026-01-01T00:00:00Z",
    updatedAt: "2026-01-01T00:00:00Z",
  };
}

function renderSheet(output: Output) {
  render(
    <MemoryRouter>
      <Provider store={configureStore({ reducer: { outputs: outputsReducer } })}>
        <OutputEditorSheet
          readOnly={false}
          open
          onClose={jest.fn()}
          pipelineId="p-1"
          output={output}
          steps={[]}
        />
      </Provider>
    </MemoryRouter>,
  );
}

async function save(): Promise<Record<string, unknown>> {
  await act(async () => {
    fireEvent.click(screen.getByRole("button", { name: "Save" }));
  });
  await waitFor(() => expect(http.patch).toHaveBeenCalled());
  return (http.patch.mock.calls[0][1] as { config?: Record<string, unknown> }).config ?? {};
}

async function listboxFor(name: string) {
  fireEvent.click(await screen.findByRole("combobox", { name }));
  return screen.findByRole("listbox");
}

async function choose(selectName: string, option: string) {
  const listbox = await listboxFor(selectName);
  await act(async () => {
    fireEvent.click(within(listbox).getByRole("option", { name: option }));
  });
}

const BASE = { chartType: "line", fieldMapping: { xAxis: "day", yAxis: "amount" } };

describe("Output editor chartOptions seam (HEL-1951)", () => {
  it("writes exactly the shared fixture when every option is set through the real controls", async () => {
    renderSheet(chartOutput(BASE));
    // line (defaults: smooth off, markers on, area off) -> every switch flipped
    fireEvent.click(await screen.findByRole("checkbox", { name: "Smooth lines" }));
    fireEvent.click(screen.getByRole("checkbox", { name: "Point markers" }));
    fireEvent.click(screen.getByRole("checkbox", { name: "Area fill" }));
    await choose("Chart type", "Bar");
    await choose("Bar orientation", "Horizontal");
    await choose("Bar stacking", "Normalized (100%)");
    fireEvent.change(screen.getByLabelText("Bar group spacing"), { target: { value: "40" } });
    await choose("Chart type", "Pie");
    fireEvent.change(screen.getByLabelText("Donut hole size"), { target: { value: "55" } });
    fireEvent.click(screen.getByRole("checkbox", { name: "Percentage labels" }));
    await choose("Chart type", "Scatter");
    await choose("Scatter point size field", "amount");
    await choose("Scatter color by field", "team");
    await choose("Chart type", "Histogram");
    await choose("Histogram field", "amount");
    fireEvent.change(screen.getByRole("spinbutton", { name: "Histogram bins" }), {
      target: { value: "12" },
    });
    const config = await save();
    expect(config.chartOptions).toEqual(fixture);
  });

  const enumCases = Object.entries(enums).flatMap(([path, values]) =>
    values.map((value, index) => [path, value, index] as const),
  );

  it("offers the server's enum values and no others", async () => {
    renderSheet(chartOutput({ ...BASE, chartType: "bar" }));
    for (const [path, values] of Object.entries(enums)) {
      const listbox = await listboxFor(
        path.endsWith("orientation") ? "Bar orientation" : "Bar stacking",
      );
      expect(within(listbox).getAllByRole("option")).toHaveLength(values.length);
      fireEvent.keyDown(listbox, { key: "Escape" });
    }
  });

  it.each(enumCases)("writes %s = %s for option number %i", async (path, value, index) => {
    renderSheet(chartOutput({ ...BASE, chartType: "bar" }));
    const listbox = await listboxFor(
      path.endsWith("orientation") ? "Bar orientation" : "Bar stacking",
    );
    await act(async () => {
      fireEvent.click(within(listbox).getAllByRole("option")[index]);
    });
    const bar = ((await save()).chartOptions as { bar: Record<string, string> }).bar;
    expect(bar[path.split(".")[1]]).toBe(value);
  });

  it("is accepted by all three Output request schemas", () => {
    for (const file of [
      "schemas/outputs/create-output-request.schema.json",
      "schemas/outputs/update-output-request.schema.json",
      "schemas/pipelines/create-pipeline-transactional-output-request.schema.json",
    ]) {
      const schema = readJson(file) as { properties: { config: object } };
      const validate = new Ajv2020({
        allErrors: true,
        strict: false,
        validateFormats: false,
      }).compile(schema.properties.config);
      expect(validate({ chartType: "bar", chartOptions: fixture })).toBe(true);
      expect(validate({ chartOptions: { bar: { stacking: "stack" } } })).toBe(false);
      expect(validate({ chartOptions: { pie: { donutHolePct: 95 } } })).toBe(false);
      expect(validate({ chartOptions: { histogram: { binCount: 1 } } })).toBe(false);
    }
  });
});
