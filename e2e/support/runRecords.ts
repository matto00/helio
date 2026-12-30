import type { APIRequestContext } from "@playwright/test";

import { currentUserId } from "./auth";
import { psql } from "./db.cjs";

// HEL-2276: setup on the run records of the spec's OWN user (every statement is anchored to it and names it).

/** Makes the runs a spec seeded a minute old. A page that opens within 3 s of a run takes it as news (the run may still be
 *  storing its rows) and reads that card's rows once more about 2 s later, which a "no rows request" count would see. */
export async function ageSeededRuns(request: APIRequestContext): Promise<void> {
  const userId = await currentUserId(request);
  psql(
    `UPDATE pipeline_runs SET started_at = started_at - interval '1 minute', completed_at = completed_at - interval '1 minute'
      WHERE pipeline_id IN (SELECT id FROM pipelines WHERE owner_id = '${userId}'::uuid)`,
    { label: "age seeded runs", anchorUserId: userId },
  );
}

/** Empties the user's window of the pipeline-run limit (10 runs a minute), for a spec that must run more pipelines than
 *  that. The general request limit has its own test hook (`rateWindowReset.ts`), which does not touch this one. */
export async function clearRunRateWindow(request: APIRequestContext): Promise<void> {
  const userId = await currentUserId(request);
  psql(`DELETE FROM pipeline_run_rate_window WHERE user_id = '${userId}'::uuid`, {
    label: "clear run window",
    anchorUserId: userId,
  });
}
