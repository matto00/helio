// HEL-1392 design.md D3 — one shared, in-memory cache of `GET /api/outputs/:id` results.
//
// Concurrent consumers share one in-flight request; a result is served to a later consumer only
// while its Output is retained (`outputFreshness`) and nothing has invalidated it since. A failed
// fetch is evicted, never cached.

import { getSessionEpoch } from "../../../shared/session/sessionEpoch";
import { declareSessionResetCoverage } from "../../../shared/session/sessionReset";
import { preloadChartPanel } from "../ui/renderers/chartPanelModule";
import { fetchPublicOutputMeta } from "../../dashboards/services/publicDashboardService";
import { serverNowMs } from "../../dashboards/tabs/serverClock";
import { getOutputById } from "../../pipelines/services/outputService";
import type { DashboardChange } from "../../dashboards/tabs/tabTypes";
import type { Output, PublicOutputMeta } from "../../pipelines/types/output";
import { openRunReadWindow, waitsForRepeat } from "../../../services/runReadBatch";
import {
  currentGeneration,
  currentInvalidationSequence,
  invalidatePipeline,
  isRetained,
  onFreshnessReset,
  pipelineIdOfOutput,
  registerOutputPipeline,
  subscribeOutputRefresh,
} from "./outputFreshness";
import { setOutputWriteThrough } from "./outputSettingsSaved";

interface Entry {
  promise: Promise<Output>;
  value?: Output;
  generation: number;
  /** HEL-1773: true when this entry was read through a shared dashboard's per-panel route (a stub with no owner and no
   *  pipeline). An entry is only ever served, shared or captured for the route it came from: a scope change never lets an
   *  owned dashboard render a stub, nor a shared one render an owner's copy. */
  scoped: boolean;
  /** HEL-2172 D3: server time (`serverNowMs`) when the read that produced this entry STARTED, never when it finished: a read that
   *  saw the old row but finished after a save must still compare older than that save. It is the version of a scoped entry,
   *  which carries no `updatedAt` of its own. */
  fetchedAt: number;
  /** HEL-2276 D12: this tab's clock when the read started (0 for a restored copy), for the 60 s a run leaves it usable. */
  readAt: number;
  /** A run has been announced since the read: from 60 s of age it is to be read again. */
  afterRun?: boolean;
  /** True while a dashboard card's joined read is in flight (leaving the dashboard may cancel it). */
  joining?: boolean;
}

/** HEL-2276 D12: how long Output metadata stays usable across runs. */
export const META_AFTER_RUN_MS = 60_000;
/** A due entry nothing has re-read this long after its 60 s is re-read by the page's one timer. */
const META_REREAD_WAIT_MS = 5_000;

const cache = new Map<string, Entry>();
let expiryTimer: ReturnType<typeof setTimeout> | null = null;
const rereading = new Map<string, Promise<Output>>();
const schemaListeners = new Map<string, Set<(output: Output) => void>>();

/** HEL-1773 -- THE one seam that decides how an Output's metadata is read. A panel on a dashboard the caller does not
 *  own (a named grantee, editor or viewer) has no business at `GET /api/outputs/:id`: that route is gated only by RLS on
 *  the Output's pipeline, which a dashboard-only grant does not satisfy in production. `fetchPanels` registers each such
 *  panel here (`scopeOutputToPanel`), and every consumer of `fetchOutputMeta` / `useOutputMeta` then reads the same
 *  Output through the dashboard-scoped `.../panels/:panelId/output-meta` route instead. An owner's dashboard clears the
 *  entry (`unscopeOutput`), so an Output the caller owns is never read through the narrower route. */
interface PanelScope {
  dashboardId: string;
  panelId: string;
}
const panelScopes = new Map<string, PanelScope>();

export function scopeOutputToPanel(outputId: string, dashboardId: string, panelId: string): void {
  panelScopes.set(outputId, { dashboardId, panelId });
}

export function unscopeOutput(outputId: string): void {
  panelScopes.delete(outputId);
}

/** The panel scope `outputId` is read through, or `undefined` when it is read through the Output route. */
export function getOutputPanelScope(outputId: string): PanelScope | undefined {
  return panelScopes.get(outputId);
}

/** The per-panel `output-meta` response as the `Output` the renderers take. It carries none of the Output's identity
 *  beyond what the route returns: no pipeline (so no run freshness), no owner (so a table can never persist a column
 *  change through `PATCH /api/outputs/:id`), no name or timestamps. */
function outputFromPublicMeta(outputId: string, meta: PublicOutputMeta): Output {
  return {
    id: outputId,
    pipelineId: "",
    ownerId: "",
    name: "",
    kind: meta.kind,
    config: meta.config,
    schema: meta.schema,
    createdAt: "",
    updatedAt: "",
  };
}
/** HEL-1744: an Output's kind never changes after it is created, so a resolved kind outlives the metadata's freshness (a run's
 *  invalidation drops the held value, not the kind). It lets a panel know it is an insight and skip rows after a run. */
const knownKinds = new Map<string, string>();
onFreshnessReset(() => {
  cache.clear();
  knownKinds.clear();
  panelScopes.clear();
  rereading.clear();
  if (expiryTimer !== null) clearTimeout(expiryTimer);
  expiryTimer = null;
});
declareSessionResetCoverage(
  "features/panels/state/outputMetaCache.ts",
  ["cache", "panelScopes", "knownKinds", "rereading", "expiryTimer", "schemaListeners"],
  "outputFreshness",
);

// HEL-2043: an apply or an Undo changed Outputs: nothing held may be served or captured any more. Every mounted panel then reads its
// own again (its hook subscribes after this module loads, so it runs after this); an Output nobody shows is simply fetched when next shown.
subscribeOutputRefresh(() => cache.clear());

/** HEL-2043: the Outputs a refresh (an apply or an Undo) delivered, by identity, each with its own increasing number. A table is
 *  handed the number of the Output it renders: a change of it means "the saved config just arrived by a refresh" (adopt it per
 *  field, never write it), and it does not stay true afterwards. 0 for anything not delivered by a refresh. */
const refreshDelivered = new WeakMap<object, number>();
let refreshCounter = 0;
export function markRefreshDelivered(output: Output): void {
  if (!refreshDelivered.has(output)) refreshDelivered.set(output, ++refreshCounter);
}
export function refreshSeqOf(output: object | null | undefined): number {
  return (output != null && refreshDelivered.get(output)) || 0;
}

/** The kind this session has resolved for `outputId`, or `undefined` if it never has. */
export function getKnownOutputKind(outputId: string): string | undefined {
  return knownKinds.get(outputId);
}

/** Records `outputId`'s kind and, for a chart, starts loading the chart code (HEL-1760): it overlaps the rows fetch instead of
 *  waiting for the chart component to mount. `chartPanelModule` holds no React and no state. */
function noteKind(outputId: string, kind: string): void {
  knownKinds.set(outputId, kind);
  if (kind === "chart") preloadChartPanel();
}

function isServable(outputId: string, entry: Entry): boolean {
  return (
    entry.scoped === panelScopes.has(outputId) &&
    entry.generation === currentGeneration(outputId) &&
    isRetained(outputId)
  );
}

/** Read a run ago and 60 s old: still shown (`getOutputMetaCached`), and read again by the next `fetchOutputMeta`. */
function isExpired(entry: Entry): boolean {
  return entry.afterRun === true && Date.now() - entry.readAt >= META_AFTER_RUN_MS;
}

/** The held metadata for `outputId`, or `undefined` when none is held or it may be stale. */
export function getOutputMetaCached(outputId: string): Output | undefined {
  const entry = cache.get(outputId);
  return entry?.value !== undefined && isServable(outputId, entry) ? entry.value : undefined;
}

/** Resolves `outputId`'s metadata, sharing one network request among concurrent callers. A dashboard card asks with
 *  `join`; a caller that does not is never handed a joined read still in flight, which leaving that dashboard cancels. */
export function fetchOutputMeta(
  outputId: string,
  { join = false }: { join?: boolean } = {},
): Promise<Output> {
  const existing = cache.get(outputId);
  const current =
    existing !== undefined &&
    existing.scoped === panelScopes.has(outputId) &&
    existing.generation === currentGeneration(outputId);
  // A joined read still in flight is not handed to a caller it may not serve: one that did not ask to join, or a mount
  // with nothing to show while that read waits out a refusal.
  const notForThisCaller =
    current &&
    existing.joining === true &&
    (!join || (existing.value === undefined && waitsForRepeat({ kind: "output", outputId })));
  if (current && !isExpired(existing) && !notForThisCaller) {
    if (existing.value === undefined || isRetained(outputId)) return existing.promise;
  }
  const sequenceAtStart = currentInvalidationSequence();
  const epochAtStart = getSessionEpoch();
  const scope = panelScopes.get(outputId);
  const entry: Entry = {
    generation: currentGeneration(outputId),
    promise: undefined as never,
    scoped: scope !== undefined,
    fetchedAt: serverNowMs(),
    readAt: Date.now(),
    // HEL-2276 D12: what a run left valid stays readable while its 60 s re-read is in flight.
    value: current && (isExpired(existing) || notForThisCaller) ? existing.value : undefined,
    joining: join && scope === undefined,
  };
  const request =
    scope === undefined
      ? join
        ? getOutputById(outputId, { join })
        : getOutputById(outputId)
      : fetchPublicOutputMeta(scope.dashboardId, scope.panelId).then((meta) =>
          outputFromPublicMeta(outputId, meta),
        );
  entry.promise = request.then(
    (output) => {
      // HEL-1634: a read that started in an earlier session hands its result to its own callers only.
      if (epochAtStart !== getSessionEpoch()) return output;
      // A panel-scoped read has no pipeline to register (its Output is never refreshed from run events).
      if (scope === undefined) registerOutputPipeline(outputId, output.pipelineId);
      noteKind(outputId, output.kind);
      // An invalidation that landed while this was in flight means the result may predate a write:
      // hand it to the callers that asked, but never serve it to a later mount.
      if (currentInvalidationSequence() !== sequenceAtStart) {
        if (cache.get(outputId) === entry) cache.delete(outputId);
        return output;
      }
      // A superseded request (its scope changed while in flight) hands its result to its own callers only.
      if (cache.get(outputId) !== entry) return output;
      entry.value = output;
      entry.joining = false;
      entry.generation = currentGeneration(outputId);
      return output;
    },
    (err: unknown) => {
      if (cache.get(outputId) === entry) cache.delete(outputId);
      throw err;
    },
  );
  cache.set(outputId, entry);
  return entry.promise;
}

/** HEL-1575 D5: the held metadata regardless of retention, for capturing a warm entry. */
export function peekOutputMeta(outputId: string): Output | undefined {
  const entry = cache.get(outputId);
  // A per-panel stub (no owner, no pipeline) is never captured: a warm copy is restored on the owner's own dashboard.
  return entry?.scoped === true ? undefined : entry?.value;
}

/** HEL-1575 D5 step 3: seeds a restored copy of `outputId`'s metadata. Registers its pipeline (so a
 *  pipeline-level invalidation reaches the Output) and stamps the CURRENT generation: the counters
 *  restart at zero on a page load, so the generation it was fetched under is meaningless now. */
export function seedOutputMeta(outputId: string, meta: Output): void {
  registerOutputPipeline(outputId, meta.pipelineId);
  noteKind(outputId, meta.kind);
  // HEL-2172 D3b: never overwrite a held owner entry whose own last-saved time is equal or newer: a stored copy (older, or taken
  // before a save this tab already read) must not put back settings the tab has since replaced.
  const held = cache.get(outputId);
  if (held?.value !== undefined && !held.scoped && savedAtMs(held.value) >= savedAtMs(meta)) return;
  cache.set(outputId, {
    promise: Promise.resolve(meta),
    value: meta,
    generation: currentGeneration(outputId),
    scoped: false,
    fetchedAt: savedAtMs(meta),
    readAt: 0,
  });
}

/** An owner Output's own last-saved time in ms, or -Infinity when it has none readable (it then never beats another). */
function savedAtMs(output: Output): number {
  const at = Date.parse(output.updatedAt);
  return Number.isFinite(at) ? at : Number.NEGATIVE_INFINITY;
}

/** HEL-2172 D3a: change signals landed. Every held entry whose Output was saved after the entry's version is evicted: an owner
 *  entry is compared with its own `updatedAt`, a scoped (per-panel) entry and an in-flight read with the instant the read started.
 *  Eviction takes effect on the NEXT read: it does not refetch a mounted card (that would turn every 2-minute signal refresh
 *  into a refetch of every mounted Output), and the active dashboard is live and refreshed by its own paths. */
export function evictOutputsSettingsNewerThan(outputs: DashboardChange["outputs"]): void {
  for (const { outputId, settingsUpdatedAt } of outputs) {
    const entry = cache.get(outputId);
    const saved = settingsUpdatedAt ? Date.parse(settingsUpdatedAt) : Number.NaN;
    if (entry === undefined || !Number.isFinite(saved)) continue;
    const version =
      entry.value !== undefined && !entry.scoped && Number.isFinite(savedAtMs(entry.value))
        ? savedAtMs(entry.value)
        : entry.fetchedAt;
    if (saved > version) cache.delete(outputId);
  }
}

/** HEL-2172 D4.1: an Output a save in this tab returned is the newest word on its settings. Written through at the current
 *  generation (the save already invalidated the old one), unless the held entry is newer (a response that landed out of order). */
function writeThroughSavedOutput(output: Output): void {
  const held = cache.get(output.id);
  if (held?.value !== undefined && !held.scoped && savedAtMs(held.value) > savedAtMs(output))
    return;
  registerOutputPipeline(output.id, output.pipelineId);
  noteKind(output.id, output.kind);
  // The two read-only fields a save's response may not carry (the pipeline owner's history availability and the server's limits)
  // stay what the last read said, so the editor's History toggle does not flip to disabled until the next read.
  const carried = held?.value !== undefined && !held.scoped ? held.value : undefined;
  const value: Output = {
    ...output,
    historyPayloadsAvailable: output.historyPayloadsAvailable ?? carried?.historyPayloadsAvailable,
    historyPayloadLimits: output.historyPayloadLimits ?? carried?.historyPayloadLimits,
  };
  cache.set(output.id, {
    promise: Promise.resolve(value),
    value,
    generation: currentGeneration(output.id),
    scoped: false,
    fetchedAt: savedAtMs(output),
    readAt: Date.now(),
  });
}
setOutputWriteThrough(writeThroughSavedOutput);

/** HEL-2276 D12: invalidates the pipelines of runs about to be announced, carrying over the metadata that was valid just
 *  before. All at once, and before any listener reads: a read that a later invalidation overtakes is dropped. Metadata a
 *  write had invalidated is behind already and is not revived. */
export function invalidateForRun(pipelineIds: readonly string[]): void {
  const ran = new Set(pipelineIds);
  const carried = [...cache].filter(
    ([outputId, entry]) =>
      entry.value !== undefined &&
      !entry.scoped &&
      ran.has(pipelineIdOfOutput(outputId) ?? "") &&
      entry.generation === currentGeneration(outputId),
  );
  ran.forEach(invalidatePipeline);
  for (const [outputId, entry] of carried) {
    entry.generation = currentGeneration(outputId);
    entry.afterRun = true;
  }
  scheduleExpiry();
}

/** The entries of mounted cards that a run has passed and that are still current. */
function afterRunEntries(): [string, Entry][] {
  return [...cache].filter(
    ([outputId, entry]) =>
      entry.afterRun === true && isRetained(outputId) && isServable(outputId, entry),
  );
}

// One timer for the page: a mounted card whose pipeline stopped running is still read again once its 60 s are over.
function scheduleExpiry(): void {
  if (expiryTimer !== null) clearTimeout(expiryTimer);
  expiryTimer = null;
  const due = Math.min(
    ...afterRunEntries().map(([, e]) => e.readAt + META_AFTER_RUN_MS + META_REREAD_WAIT_MS),
  );
  if (!Number.isFinite(due)) return;
  const wait = Math.max(META_REREAD_WAIT_MS, due - Date.now());
  expiryTimer = setTimeout(() => {
    expiryTimer = null;
    const stale = afterRunEntries().filter(([, entry]) => isExpired(entry));
    // Joined into one request (D10).
    if (stale.length > 0) openRunReadWindow();
    for (const [id] of stale) void fetchOutputMeta(id, { join: true }).catch(() => undefined);
    scheduleExpiry();
  }, wait);
}

/** HEL-2276 D12: a mounted card is handed the new metadata when an Output's columns changed. */
export function subscribeOutputSchema(
  outputId: string,
  listener: (output: Output) => void,
): () => void {
  const listeners = schemaListeners.get(outputId) ?? new Set();
  schemaListeners.set(outputId, listeners.add(listener));
  return () => {
    listeners.delete(listener);
    if (listeners.size === 0) schemaListeners.delete(outputId);
  };
}

/** Reads `outputId`'s metadata again now, whatever its age, and hands it to the mounted cards. */
export function rereadOutputSchema(outputId: string): Promise<Output> {
  const running = rereading.get(outputId);
  if (running) return running;
  const held = cache.get(outputId);
  if (held?.value !== undefined && !held.scoped) {
    held.afterRun = true;
    held.readAt = 0;
  }
  openRunReadWindow();
  const read = fetchOutputMeta(outputId, { join: true })
    .then((output) => {
      schemaListeners.get(outputId)?.forEach((listener) => listener(output));
      return output;
    })
    .finally(() => rereading.delete(outputId));
  rereading.set(outputId, read);
  return read;
}

/** `shown` with `schema`, and nothing else changed: its config is the same object (a table's unsaved settings live on
 *  top of it), and it keeps its refresh number, so it is not adopted as a newly saved config. */
export function withSchema(shown: Output, schema: Output["schema"]): Output {
  if (JSON.stringify(shown.schema) === JSON.stringify(schema)) return shown;
  const next = { ...shown, schema };
  const seq = refreshDelivered.get(shown);
  if (seq !== undefined) refreshDelivered.set(next, seq);
  return next;
}
