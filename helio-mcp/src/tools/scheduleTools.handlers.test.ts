/**
 * The pipeline-schedule and dashboard-rename handlers.
 *
 * Split from `scheduleTools.test.ts` (HEL-1945); the describe titles and test names are unchanged.
 */

import { HelioApiError } from "../httpClient.js";
import type { HelioApi } from "../helioApi.js";
import type { DashboardResponse, PipelineScheduleResponse } from "../types.js";
import {
  deletePipelineScheduleHandler,
  getPipelineScheduleHandler,
  setPipelineScheduleHandler,
  updateDashboardHandler,
} from "./scheduleTools.js";

function makeFakeApi(overrides: Partial<Record<keyof HelioApi, unknown>> = {}): HelioApi {
  const fake = {
    getPipelineSchedule: async () => {
      throw new Error("getPipelineSchedule not stubbed");
    },
    setPipelineSchedule: async () => {
      throw new Error("setPipelineSchedule not stubbed");
    },
    deletePipelineSchedule: async () => {
      throw new Error("deletePipelineSchedule not stubbed");
    },
    updateDashboard: async () => {
      throw new Error("updateDashboard not stubbed");
    },
    ...overrides,
  };
  return fake as unknown as HelioApi;
}

const schedule: PipelineScheduleResponse = {
  id: "sched-1",
  pipelineId: "pipe-1",
  kind: "cron",
  expression: "0 9 * * *",
  enabled: true,
  timezone: "UTC",
  createdAt: "2026-01-01T00:00:00Z",
  updatedAt: "2026-01-01T00:00:00Z",
};

describe("getPipelineScheduleHandler", () => {
  it("returns the schedule from api.getPipelineSchedule", async () => {
    const api = makeFakeApi({ getPipelineSchedule: async () => schedule });

    const result = await getPipelineScheduleHandler(api, "pipe-1");

    expect(result).toBe(schedule);
  });

  it("propagates a 404 HelioApiError (no-schedule case) as a rejected promise, not a converted success value", async () => {
    const api = makeFakeApi({
      getPipelineSchedule: async () => {
        throw new HelioApiError(
          404,
          "/api/pipelines/pipe-1/schedule",
          "Pipeline schedule not found",
        );
      },
    });

    await expect(getPipelineScheduleHandler(api, "pipe-1")).rejects.toMatchObject({
      status: 404,
      message: "Pipeline schedule not found",
    });
  });
});

describe("setPipelineScheduleHandler", () => {
  it("calls api.setPipelineSchedule with the correct pipelineId and an enabled-omitted body when enabled is not supplied", async () => {
    let calledPipelineId: string | undefined;
    let calledBody: unknown;
    const api = makeFakeApi({
      setPipelineSchedule: async (pipelineId: string, body: unknown) => {
        calledPipelineId = pipelineId;
        calledBody = body;
        return schedule;
      },
    });

    await setPipelineScheduleHandler(api, {
      pipelineId: "pipe-1",
      kind: "cron",
      expression: "0 9 * * *",
      timezone: "UTC",
    });

    expect(calledPipelineId).toBe("pipe-1");
    expect(calledBody).toEqual({ kind: "cron", expression: "0 9 * * *", timezone: "UTC" });
    expect("enabled" in (calledBody as object)).toBe(false);
  });

  it("issues the SAME call shape (same pipelineId, upsert) on a second call against the same pipeline", async () => {
    const calls: unknown[] = [];
    const api = makeFakeApi({
      setPipelineSchedule: async (pipelineId: string, body: unknown) => {
        calls.push({ pipelineId, body });
        return schedule;
      },
    });

    const args = { pipelineId: "pipe-1", kind: "cron", expression: "0 9 * * *", timezone: "UTC" };
    await setPipelineScheduleHandler(api, args);
    await setPipelineScheduleHandler(api, args);

    expect(calls).toHaveLength(2);
    expect(calls[0]).toEqual(calls[1]);
  });

  it("propagates a 400 HelioApiError from a malformed expression as a rejected promise with the backend's message", async () => {
    const api = makeFakeApi({
      setPipelineSchedule: async () => {
        throw new HelioApiError(
          400,
          "/api/pipelines/pipe-1/schedule",
          "Invalid cron expression: expected 5 fields, got 3",
        );
      },
    });

    await expect(
      setPipelineScheduleHandler(api, {
        pipelineId: "pipe-1",
        kind: "cron",
        expression: "bad",
        timezone: "UTC",
      }),
    ).rejects.toMatchObject({
      status: 400,
      message: "Invalid cron expression: expected 5 fields, got 3",
    });
  });
});

describe("deletePipelineScheduleHandler", () => {
  it("returns { deleted: true, pipelineId } from api.deletePipelineSchedule", async () => {
    const api = makeFakeApi({
      deletePipelineSchedule: async (pipelineId: string) => ({
        deleted: true as const,
        pipelineId,
      }),
    });

    const result = await deletePipelineScheduleHandler(api, "pipe-1");

    expect(result).toEqual({ deleted: true, pipelineId: "pipe-1" });
  });

  it("propagates a 404 HelioApiError (deleting an absent schedule) rather than resolving to a success value", async () => {
    const api = makeFakeApi({
      deletePipelineSchedule: async () => {
        throw new HelioApiError(
          404,
          "/api/pipelines/pipe-1/schedule",
          "Pipeline schedule not found",
        );
      },
    });

    await expect(deletePipelineScheduleHandler(api, "pipe-1")).rejects.toMatchObject({
      status: 404,
      message: "Pipeline schedule not found",
    });
  });
});

describe("updateDashboardHandler", () => {
  const appearance = { background: "#111", gridBackground: "#222" };

  it("calls api.updateDashboard with the dashboardId and exactly the supplied fields", async () => {
    let calledArgs: unknown[] | undefined;
    const response = { id: "dash-1", name: "Renamed" } as unknown as DashboardResponse;
    const api = makeFakeApi({
      updateDashboard: async (...args: unknown[]) => {
        calledArgs = args;
        return response;
      },
    });

    const result = await updateDashboardHandler(api, { dashboardId: "dash-1", name: "Renamed" });

    expect(calledArgs).toEqual(["dash-1", { name: "Renamed" }]);
    expect(result).toBe(response);
  });

  it("passes an appearance-only update", async () => {
    let calledArgs: unknown[] | undefined;
    const api = makeFakeApi({
      // HEL-2084: a colour-only update first reads the stored canvas (to keep it); this dashboard has none.
      listDashboards: async () => ({
        items: [{ id: "dash-1", appearance }],
        total: 1,
        offset: 0,
        limit: 200,
      }),
      updateDashboard: async (...args: unknown[]) => {
        calledArgs = args;
        return {};
      },
    });
    await updateDashboardHandler(api, { dashboardId: "dash-1", appearance });
    expect(calledArgs).toEqual(["dash-1", { appearance }]);
  });

  it("rejects neither name nor appearance before any request", async () => {
    const api = makeFakeApi();
    await expect(updateDashboardHandler(api, { dashboardId: "dash-1" })).rejects.toThrow(
      /name.*appearance/,
    );
  });

  it("rejects an appearance missing a key before any request", async () => {
    const api = makeFakeApi();
    await expect(
      updateDashboardHandler(api, {
        dashboardId: "dash-1",
        appearance: { background: "#111" } as unknown as typeof appearance,
      }),
    ).rejects.toThrow(/gridBackground/);
  });
});
