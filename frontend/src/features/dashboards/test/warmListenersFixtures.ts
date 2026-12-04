import { dash } from "../../../test/tabsTestStore";
import { outputPanel } from "../../../test/warmFixtures";
import type { Dashboard } from "../types/dashboard";

export const ago = (ms: number) => new Date(Date.now() - ms).toISOString();
export const panel = (id: string, dashboardId: string) => outputPanel(id, dashboardId, "o1");
export const d = (id: string): Dashboard => dash(id);
