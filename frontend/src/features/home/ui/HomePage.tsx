import { isSharedDashboard } from "../../dashboards/state/dashboardAccess";
import { useCallback, useEffect, useMemo, useState } from "react";
import { useNavigate } from "react-router-dom";

import "./HomePage.css";
import { useAppDispatch, useAppSelector } from "../../../hooks/reduxHooks";
import { useNow } from "../../../hooks/useNow";
import { getServerOffsetMs } from "../../dashboards/tabs/serverClock";
import { reopenOnboarding } from "../../onboarding/state/onboardingSlice";
import { subscribeEditsApplied } from "../../patchSets/state/editsApplied";
import { useChangedDashboardIds } from "../hooks/useChangedDashboardIds";
import { useRecentChanges } from "../hooks/useRecentChanges";
import { useShelfContent } from "../hooks/useShelfContent";
import { loadHomeSummary } from "../state/homeSummarySlice";
import type { SummarySentenceInput } from "../utils/buildSummarySentence";
import { collectKeyNumbers } from "../utils/keyNumbers";
import { shelfOrder } from "../utils/shelfOrder";
import type { SummaryLoadState } from "./summaryLoadState";
import { DashboardShelf } from "./DashboardShelf";
import { HomeOpeningLine } from "./HomeOpeningLine";
import { KeyNumbersStrip } from "./KeyNumbersStrip";
import { NeedsAttention } from "./NeedsAttention";
import { PipelineRunsCard } from "./PipelineRunsCard";
import { RecentlyChanged } from "./RecentlyChanged";
import { UpNext } from "./UpNext";

/** The Home page (`/home`, HEL-1578): the opening line, the dashboard shelf, the 24h pipeline timeline, Needs
 *  attention and Up next. It adds exactly one request of its own (`GET /api/home-summary`) and reuses the dashboards
 *  list the shell already loads. Loading it records no dashboard view. */
export function HomePage() {
  const dispatch = useAppDispatch();
  const navigate = useNavigate();
  const summary = useAppSelector((state) => state.homeSummary);
  const dashboards = useAppSelector((state) => state.dashboards);
  const changedIds = useChangedDashboardIds();
  const currentUserId = useAppSelector((state) => state.auth?.currentUser?.id ?? null);
  // HEL-1773: dashboards shared with the user are listed on the shelf, marked "Shared".
  const sharedIds = new Set(
    dashboards.items.filter((d) => isSharedDashboard(d, currentUserId)).map((d) => d.id),
  );
  // A 60s tick moves the now line and the relative times without a request; the offset keeps it on server time.
  const tick = useNow(60_000);
  const now = tick + getServerOffsetMs();

  const [refreshTick, setRefreshTick] = useState(0);
  useEffect(() => subscribeEditsApplied(() => setRefreshTick((n) => n + 1)), []);

  const refetch = useCallback(() => {
    void dispatch(loadHomeSummary());
  }, [dispatch]);
  // After a Retry / Run now: the refetch must land, even when another request is in flight right now.
  const refetchAfterRun = useCallback(() => {
    void dispatch(loadHomeSummary({ queueIfBusy: true }));
  }, [dispatch]);

  useEffect(() => {
    if (summary.refetchQueued && !summary.inFlight) refetch();
  }, [summary.refetchQueued, summary.inFlight, refetch]);

  // HEL-2043: an apply or an Undo while Home is open: the summary reads again, no loading state (the data stays until it lands).
  useEffect(() => subscribeEditsApplied(refetchAfterRun), [refetchAfterRun]);

  useEffect(() => {
    refetch();
    function onVisible() {
      if (document.visibilityState === "visible") refetch();
    }
    document.addEventListener("visibilitychange", onVisible);
    return () => document.removeEventListener("visibilitychange", onVisible);
  }, [refetch]);

  const data = summary.data;
  const loadState: SummaryLoadState =
    data !== null ? "ready" : summary.status === "failed" ? "failed" : "loading";
  // The shelf's four dashboards are read once (panel lists, then their Outputs) for the card icons, the key numbers
  // and the recently changed feed. Lazy and never awaited by the page; a failed read leaves the plain skeleton cards.
  const shelfDashboards = useMemo(
    () => shelfOrder(dashboards.items, changedIds),
    [dashboards.items, changedIds],
  );
  const content = useShelfContent(shelfDashboards, dashboards.status === "succeeded", refreshTick);
  const keyNumbers = useMemo(
    () => collectKeyNumbers(shelfDashboards, content.byDashboard),
    [shelfDashboards, content.byDashboard],
  );
  const recent = useRecentChanges(shelfDashboards, content, now);
  const sideEmpty =
    loadState === "ready" &&
    data !== null &&
    data.attention.length === 0 &&
    data.upNext.length === 0;

  const sentenceInput: SummarySentenceInput | null | "unavailable" =
    data === null
      ? summary.status === "failed"
        ? "unavailable"
        : null
      : {
          changedDashboards: dashboards.items.filter((dashboard) => changedIds.has(dashboard.id))
            .length,
          failedRuns: data.attention.filter(
            (item) => item.kind === "failed" && item.resolvedAt === null,
          ).length,
          stuckRuns: data.attention.filter((item) => item.kind === "stuck").length,
          missedRuns: data.attention.filter((item) => item.kind === "missed").length,
        };

  return (
    <section className="home-page" aria-label="Home">
      <HomeOpeningLine now={now} input={sentenceInput} />
      <KeyNumbersStrip numbers={keyNumbers} />
      <DashboardShelf
        content={content.byDashboard}
        dashboards={dashboards.items}
        status={dashboards.status}
        changedIds={changedIds}
        sharedIds={sharedIds}
        now={now}
        onStepByStep={() => {
          dispatch(reopenOnboarding());
          void navigate("/dashboards", { state: { stepByStep: true } });
        }}
      />
      <div className="home-page__grid">
        <PipelineRunsCard
          summary={data}
          status={summary.status}
          error={summary.error}
          now={now}
          onRetry={refetch}
        />
        <div className={`home-page__side${sideEmpty ? " home-page__side--quiet" : ""}`}>
          <RecentlyChanged changes={recent} now={now} />
          <NeedsAttention
            items={data?.attention ?? []}
            load={loadState}
            now={now}
            onRefetch={refetchAfterRun}
            onRetryLoad={refetch}
          />
          <UpNext items={data?.upNext ?? []} load={loadState} />
        </div>
      </div>
    </section>
  );
}
