// The live-schedule parts of PipelineScheduleDialog: what a schedule under one minute allows, and the notice on a
// schedule the system set to one minute.

import { useEffect, useState } from "react";

import { useAppSelector } from "../../../../hooks/reduxHooks";
import { getLiveScheduleLimits } from "../../services/pipelineService";
import type { LiveScheduleLimits, PipelineSchedule } from "../../types/pipelineSchedule";
import type { PipelineRoot } from "../../types/pipelineStep";
import {
  DEFAULT_MIN_LIVE_SECONDS,
  INTERVAL_PATTERN,
  isLiveInterval,
} from "./PipelineScheduleDialogShared";

/** Source types whose provider meters or limits requests. */
const METERED_SOURCE_TYPES: ReadonlySet<string> = new Set(["rest_api", "sql", "twitch"]);

/** The caller's live-schedule limits, read each time `active` turns true. `null` while loading or if the read failed
 *  (the server still enforces every limit on save). */
export function useLiveScheduleLimits(active: boolean): LiveScheduleLimits | null {
  const [limits, setLimits] = useState<LiveScheduleLimits | null>(null);
  useEffect(() => {
    if (!active) return undefined;
    let cancelled = false;
    getLiveScheduleLimits().then(
      (next) => {
        if (!cancelled) setLimits(next);
      },
      () => {
        if (!cancelled) setLimits(null);
      },
    );
    return () => {
      cancelled = true;
    };
  }, [active]);
  return limits;
}

function countText(limits: LiveScheduleLimits, alreadyLive: boolean): string {
  const left = Math.max(0, limits.maxLive - limits.usedLive);
  const remaining = `You have ${left} of ${limits.maxLive} live schedules left.`;
  if (alreadyLive) return `This schedule already counts as one of them. ${remaining}`;
  if (left > 0) return remaining;
  return `You have used all ${limits.maxLive} of your live schedules. 1 minute or slower still works.`;
}

export function LiveScheduleHint({
  limits,
  schedule,
  roots,
}: {
  limits: LiveScheduleLimits | null;
  schedule: PipelineSchedule | null;
  roots: readonly PipelineRoot[];
}) {
  const metered = useAppSelector((state) =>
    (state.sources?.items ?? []).some(
      (source) =>
        METERED_SOURCE_TYPES.has(source.type) && roots.some((r) => r.dataSourceId === source.id),
    ),
  );
  if (limits !== null && limits.maxLive === 0) {
    return (
      <p className="pipeline-schedule-dialog__hint">
        Your plan does not include live schedules (under 1 minute). 1 minute or slower works.
      </p>
    );
  }
  const alreadyLive =
    schedule !== null &&
    schedule.enabled &&
    schedule.kind === "interval" &&
    isLiveInterval(schedule.expression);
  return (
    <div className="pipeline-schedule-dialog__live">
      <p className="pipeline-schedule-dialog__hint">
        Under 1 minute is a live schedule. The shortest interval is{" "}
        {limits?.minIntervalSeconds ?? DEFAULT_MIN_LIVE_SECONDS} seconds.
      </p>
      <p className="pipeline-schedule-dialog__hint">
        If nobody has had its dashboard open for 5 minutes, it slows to once a minute.
      </p>
      {limits !== null && (
        <p className="pipeline-schedule-dialog__hint">{countText(limits, alreadyLive)}</p>
      )}
      {metered && (
        <p className="pipeline-schedule-dialog__hint">
          Your REST, SQL or Twitch provider&apos;s own request limits still apply.
        </p>
      )}
    </div>
  );
}

/** A former interval below the minimum: the interval itself was the fault, so there is nothing else to fix. */
function wasTooFast(slowedFrom: string | undefined, min: number): boolean {
  const match = INTERVAL_PATTERN.exec(slowedFrom ?? "");
  return match !== null && match[2] === "s" && Number(match[1]) < min;
}

export function SlowedScheduleNotice({
  schedule,
  limits,
}: {
  schedule: PipelineSchedule;
  limits: LiveScheduleLimits | null;
}) {
  if (!schedule.slowedReason) return null;
  const min = limits?.minIntervalSeconds ?? DEFAULT_MIN_LIVE_SECONDS;
  return (
    <div className="pipeline-schedule-dialog__notice" role="status">
      <p>
        <strong>Slowed to every 1m.</strong>
        {schedule.slowedFrom ? ` It was every ${schedule.slowedFrom}.` : ""}
      </p>
      <p>{schedule.slowedReason}</p>
      <p>
        {wasTooFast(schedule.slowedFrom, min)
          ? `To run it faster again, save an interval of ${min} seconds or more.`
          : "To run it faster again, fix that, then save the interval you want."}
      </p>
    </div>
  );
}
