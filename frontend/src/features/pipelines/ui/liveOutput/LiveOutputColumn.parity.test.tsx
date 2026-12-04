// HEL-1632 (design.md D8): the live render matches the saved panel for the same rows. Records come from the REAL client
// evaluator over a fixture pipeline; (a) is the saved panel path (`OutputPanelContent` with its history mocked) and (b) the
// live render. Chart parity is compared on the props `ChartRenderer` receives (series, mapping, grouping, type), metric
// parity on the rendered value text.

import { render, screen, waitFor } from "@testing-library/react";
import { makeHistory } from "../../../panels/history/historyFixtures";
import { resetHistoryCache } from "../../../panels/history/outputHistoryCache";
import * as historyService from "../../../panels/history/outputHistoryService";
import { keyAggregate, recordsToPanelRows } from "../../../panels/ui/outputRenderInputs";
import { type Frame } from "../../evaluator";
import { frameColumns, frameToRecords } from "../../state/liveOutput/frameRecords";
import { LiveOutputRender } from "./LiveOutputRender";
import {
  captured,
  SCHEMA,
  evaluated,
  output,
  renderSaved,
  METRIC,
  metricText,
} from "../../test/LiveOutputColumnParityFixtures";

jest.mock("../../../panels/history/outputHistoryService", () =>
  require("../../test/LiveOutputColumnParityMockFactories").outputHistoryServiceMock(),
);
jest.mock("../../../panels/services/pipelineRunFanout", () =>
  require("../../test/LiveOutputColumnParityMockFactories").pipelineRunFanoutMock(),
);
jest.mock("../../../panels/ui/renderers/ChartRenderer", () => ({
  ChartRenderer: (props: Record<string, unknown>) => {
    captured.push(props);
    return <div data-testid="chart" />;
  },
}));

const fetchHistory = jest.mocked(historyService.fetchOutputHistory);

const CHART_PROPS = [
  "appearance",
  "rawRows",
  "headers",
  "fieldMapping",
  "chartAggregate",
  "aggregationSpec",
  "chartOptions",
  "referenceMarks",
  "fieldTypes",
  "annotation",
] as const;
const chartProps = (p: Record<string, unknown>) =>
  Object.fromEntries(CHART_PROPS.map((k) => [k, p[k]]));

beforeEach(() => {
  captured.length = 0;
  resetHistoryCache();
  fetchHistory.mockReset();
  fetchHistory.mockRejectedValue(new Error("no history"));
});

describe("live render parity with the saved panel", () => {
  const records = frameToRecords(evaluated(), SCHEMA);

  it("draws the live chart without animation (it re-draws on every draft edit)", () => {
    render(
      <LiveOutputRender
        kind="chart"
        config={{ chartType: "line", fieldMapping: { xAxis: "date", yAxis: "amount" } }}
        schema={SCHEMA}
        records={records}
      />,
    );
    expect(captured.at(-1)!.noAnimation).toBe(true);
  });

  it("fixture: the evaluator produced the filtered, computed rows in schema order", () => {
    expect(records).toHaveLength(4);
    expect(Object.keys(records[0])).toEqual(["date", "region", "amount", "double_amount"]);
    expect(records[0].double_amount).toBe(20);
  });

  const CHARTS: [string, Record<string, unknown>][] = [
    [
      "a line chart with an explicit x/y mapping",
      { chartType: "line", fieldMapping: { xAxis: "date", yAxis: "amount" } },
    ],
    [
      "an aggregated bar chart",
      {
        chartType: "bar",
        fieldMapping: { xAxis: "region", yAxis: "amount" },
        aggregation: { groupBy: "region", agg: "sum", yField: "amount" },
      },
    ],
  ];
  it.each(CHARTS)("%s plots the same series, mapping and grouping", async (_name, config) => {
    const o = output("chart", config);
    renderSaved(o, records);
    await screen.findByTestId("chart");
    const saved = chartProps(captured.at(-1)!);
    captured.length = 0;
    render(<LiveOutputRender kind="chart" config={config} schema={SCHEMA} records={records} />);
    const live = chartProps(captured.at(-1)!);
    expect(live).toEqual(saved);
    expect(live.rawRows).not.toBeNull();
    if (config.aggregation) {
      expect(live.chartAggregate).toMatchObject({ seriesName: "sum(amount)" });
    }
  });

  it("shows the same metric value text and key aggregate", async () => {
    const o = output("metric", METRIC);
    const saved = renderSaved(o, records);
    await waitFor(() => expect(metricText()).toBe("68"));
    saved.unmount();
    render(<LiveOutputRender kind="metric" config={METRIC} schema={SCHEMA} records={records} />);
    expect(metricText()).toBe("68");
    expect(keyAggregate("metric", METRIC, records)).toEqual({ label: "SUM AMOUNT", value: 68 });
  });

  it("a metric whose saved history differs from the draft rows shows the draft headline live and the history one saved", async () => {
    fetchHistory.mockResolvedValue(
      makeHistory({
        compare: null,
        current: { capturedAt: "2026-10-05T10:00:00Z", rowCount: 10, value: 1204 },
      }),
    );
    const o = output("metric", METRIC);
    const saved = renderSaved(o, records);
    await waitFor(() => expect(metricText()).toBe("1204"));
    saved.unmount();
    render(<LiveOutputRender kind="metric" config={METRIC} schema={SCHEMA} records={records} />);
    expect(metricText()).toBe("68");
  });

  it("orders columns by the Output's schema, not by the key order of the rows, and a saved panel given the server's columns agrees (HEL-1705 H)", () => {
    const reversed: Frame = evaluated().map((row) =>
      Object.fromEntries(Object.entries(row).reverse()),
    );
    const config = { chartType: "line", fieldMapping: {} };
    const liveRecords = frameToRecords(reversed, SCHEMA);
    const columns = frameColumns(reversed, SCHEMA);
    render(
      <LiveOutputRender
        kind="chart"
        config={config}
        schema={SCHEMA}
        records={liveRecords}
        columns={columns}
      />,
    );
    // No x-axis mapping: the first column is the x axis, and live it is the schema's first field.
    expect(captured.at(-1)!.headers).toEqual(["date", "region", "amount", "double_amount"]);
    // A saved panel's rows now arrive with the same `columns` (the server writes them in schema order), so its headers agree
    // even though the parsed rows' own key order is the reverse.
    const savedRows = reversed.map((r) => ({ ...r }) as Record<string, unknown>);
    expect(recordsToPanelRows(savedRows, columns).headers).toEqual(captured.at(-1)!.headers);
    // Without `columns` (an old cached window) the first row's key order stands, as before.
    expect(recordsToPanelRows(savedRows).headers?.[0]).toBe("double_amount");
  });
});
