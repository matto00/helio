import { outputPanel } from "../../../test/warmFixtures";
import type { DashboardChange } from "../tabs/tabTypes";

export const ago = (ms: number) => new Date(Date.now() - ms).toISOString();

export const panelsA = [outputPanel("pa1", "a", "o1")];
export const panelsB = [outputPanel("pb1", "b", "o9")];

export function signal(id: string, over: Partial<DashboardChange> = {}): DashboardChange {
  return {
    dashboardId: id,
    contentUpdatedAt: ago(60 * 60_000),
    dataUpdatedAt: null,
    outputs: [],
    ...over,
  };
}
