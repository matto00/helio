import { httpClient } from "../../../services/httpClient";
import type { PipelineScheduleList } from "../types/pipelineSchedule";

/** `GET /api/pipeline-schedules?include=shared` (HEL-1574, HEL-2096): the caller's enabled schedules, plus those of the
 *  pipelines shared with them (each item carries `accessRole`; read-only here, schedule writes stay owner-only), plus
 *  the caller's own sources feeding them. Always one request, whatever the number of pipelines and sources. Its only
 *  consumer is the side list. spray-json omits null `nextRunAt`/`lastRunAt`, so they are normalized to `null` here. */
export async function fetchPipelineScheduleList(): Promise<PipelineScheduleList> {
  const response = await httpClient.get<{
    items: Array<Record<string, unknown>>;
    sources: Array<Record<string, unknown>>;
  }>("/api/pipeline-schedules", { params: { include: "shared" } });
  const data = response.data;
  return {
    items: data.items.map((i) => ({
      ...(i as unknown as PipelineScheduleList["items"][number]),
      nextRunAt: (i.nextRunAt as string | undefined) ?? null,
      lastRunAt: (i.lastRunAt as string | undefined) ?? null,
    })),
    sources: data.sources.map((s) => ({
      ...(s as unknown as PipelineScheduleList["sources"][number]),
      nextRunAt: (s.nextRunAt as string | undefined) ?? null,
    })),
  };
}
