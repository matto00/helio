import type { EChartsOption } from "echarts";

import type { ChartType } from "../../../utils/chartAppearance";
import type { ChartTypeOptionsMap } from "../types/panel";
import type { ReferenceMarks } from "../../../utils/referenceMarks";
import { reserveReferenceLabelRoom } from "./automaticLegend";
import { applyBarCategoryLabels } from "./barCategoryLabels";
import { applyValueAxisSplitCap, splitCapWithExtras } from "./valueAxisLabels";

export interface LabelRoomParams {
  chartType: ChartType;
  chartOptions: ChartTypeOptionsMap | null | undefined;
  referenceMarks: ReferenceMarks | null | undefined;
  /** True when `applyReferenceMarks` drew the marks (it returns its input unchanged when it draws nothing). */
  marksDrawn: boolean;
  effectiveCompact: boolean;
  barLabelWidth: number | undefined;
  /** The compact plot's label rows (`valueAxisLabelRows`); absent when the default split count fits. */
  valueAxisLabelRows: number | undefined;
}

/** HEL-1566 + HEL-1444 -- the last passes of `buildChartOption`, after the compact pass: room above the plot for a
 *  reference line's label, the bar category labels, and the value-axis split cap, which loses one label row for each of
 *  those two that took more room from a short canvas. */
export function applyLabelRoomPasses(option: EChartsOption, p: LabelRoomParams): EChartsOption {
  let built = option;
  const horizontalBar = p.chartType === "bar" && p.chartOptions?.bar?.orientation === "horizontal";
  const lineLabelRoom = p.marksDrawn && !horizontalBar && (p.referenceMarks?.lines.length ?? 0) > 0;
  if (lineLabelRoom) built = reserveReferenceLabelRoom(built);

  const marks = p.referenceMarks;
  const labels = applyBarCategoryLabels(built, {
    chartType: p.chartType,
    width: p.barLabelWidth ?? 0,
    compact: p.effectiveCompact,
    markValues: [
      ...(marks?.lines.map((l) => l.value) ?? []),
      ...(marks?.bands.flatMap((b) => [b.from, b.to]) ?? []),
    ],
  });
  built = labels.option;

  const cap = splitCapWithExtras(p.valueAxisLabelRows, labels.extraLines + (lineLabelRoom ? 1 : 0));
  return applyValueAxisSplitCap(built, cap) as EChartsOption;
}
