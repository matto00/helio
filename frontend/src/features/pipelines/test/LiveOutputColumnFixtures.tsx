import { screen } from "@testing-library/react";
import { int, type Frame } from "../evaluator";
import type { DraftStepView } from "../state/draftStepView";

export const mockBodyRenders = { count: 0 };

export const BASE: Frame = [
  { date: "a", amount: int(10) },
  { date: "b", amount: int(20) },
  { date: "c", amount: int(30) },
];
export const DRAFT: Frame = [{ date: "c", amount: int(30) }];
export const view = (over: Partial<DraftStepView> = {}): DraftStepView => ({
  status: "ok",
  count: 1,
  rows: DRAFT,
  frameStale: false,
  message: null,
  ...over,
});
export const metricValue = { selector: ".panel-content__metric-value" };
export const findValue = (text: string) => screen.findByText(text, metricValue);
export const getValue = (text: string) => screen.getByText(text, metricValue);
