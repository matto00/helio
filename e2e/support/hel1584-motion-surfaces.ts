import { type APIRequestContext, type Page } from "@playwright/test";

import { registerAndLogin } from "./auth";
import { maybeThrottleCpu } from "./cpuThrottle";
import { RECORDER, type Mode, type MotionRecord, type Theme } from "./motionRecorder";
import { seedWorld, setMotion, setTheme } from "./motionPrimitivesSeed";

export const TICKET = "HEL-1584";
const AUTH = { prefix: "hel1584", displayName: "HEL-1584" } as const;

export const cardEnters = (records: MotionRecord[]) =>
  records.filter((r) => r.name === "motion-enter" && r.target.includes("panel-grid-card"));

export async function start(
  page: Page,
  request: APIRequestContext,
  mode: Mode,
  label: string,
  theme: Theme = "light",
) {
  await page.addInitScript(RECORDER);
  await registerAndLogin(page, request, { ...AUTH, label, isolate: true });
  await setMotion(request, mode);
  await page.emulateMedia({ reducedMotion: mode === "os-reduce" ? "reduce" : "no-preference" });
  const world = await seedWorld(request, `M-${label}`);
  await setTheme(page, theme);
  await maybeThrottleCpu(page);
  return world;
}
