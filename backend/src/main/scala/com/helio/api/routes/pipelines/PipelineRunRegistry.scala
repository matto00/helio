package com.helio.api.routes.pipelines

import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.actor.typed.scaladsl.adapter._
import org.apache.pekko.actor.{Status => ActorStatus}
import org.apache.pekko.stream.{ActorAttributes, CompletionStrategy, Materializer, OverflowStrategy, StreamSubscriptionTimeoutTerminationMode}
import org.apache.pekko.NotUsed
import org.apache.pekko.stream.scaladsl.{Keep, Sink, Source}
import org.apache.pekko.util.ByteString
import spray.json._

import java.util.concurrent.ConcurrentHashMap
import scala.collection.mutable
import scala.concurrent.duration.DurationInt


/** HEL-913 R15: `nodeKind` is the explicit wire discriminator distinguishing a `nodeId` that
 *  names a pipeline ROOT from one that names a STEP -- `"root"` or `"step"`, always populated
 *  alongside `nodeId` (never one without the other). Before this, `nodeId` carried a raw id
 *  string with no way for a consumer to tell which kind of id it was without ALREADY knowing
 *  which ids in this pipeline are roots (the exact ambiguity `NodeKey`/`RootKey`/`StepKey`
 *  exists internally to eliminate; this closes the same gap on the wire). */
final case class RunStatusEvent(
    status:   String,
    rowCount: Option[Int]    = None,
    errorLog: Option[String] = None,
    // HEL-905 (design.md Decision 6): identifies the node a "node-progress" event describes.
    // HEL-913 R15: `nodeKind` (below) is the discriminator; `nodeId` alone is now ambiguous
    // under multi-root without it.
    nodeId:   Option[String] = None,
    nodeKind: Option[String] = None,
    // HEL-1174 (design.md Decision 3, option (i)): the run this event belongs to. Lets the
    // live-event path (`pipelineRunFanout.ts`) set `entry.lastObservedRunId` directly at the
    // point it fires, the same bookkeeping the reconcile-on-connect path
    // (`GET .../runs/latest`) performs -- one code path either way, and avoids the redundant
    // extra "new run" firing the no-wire-change alternative would otherwise risk on the very
    // next reconnect.
    runId:    Option[String] = None
)

object RunStatusEvent {
  val TerminalStatuses: Set[String] = Set("succeeded", "failed", "dry_run")

  def isTerminal(status: String): Boolean = TerminalStatuses.contains(status)

  /**
   * Encode the event as an SSE wire-format ByteString.
   *
   * Wire format example:
   *   event: run-status\n
   *   data: {"status":"queued"}\n
   *   \n
   */
  def toSseBytes(event: RunStatusEvent): ByteString = {
    val fields = mutable.LinkedHashMap[String, JsValue](
      "status" -> JsString(event.status)
    )
    event.rowCount.foreach(n => fields("rowCount") = JsNumber(n))
    event.errorLog.foreach(s => fields("errorLog") = JsString(s))
    event.nodeId.foreach(s => fields("nodeId") = JsString(s))
    event.nodeKind.foreach(s => fields("nodeKind") = JsString(s))
    event.runId.foreach(s => fields("runId") = JsString(s))
    val json = JsObject(fields.toMap).compactPrint
    ByteString("event: run-status\ndata: " + json + "\n\n")
  }
}


/** HEL-2276: one subscription to many pipelines. `source` yields each finished run with its pipeline id and stays open
 *  across runs. `remove` takes one pipeline out; `close` takes out all of them and completes the source. */
final class SharedRunSubscription private[pipelines] (
    val source: Source[(String, RunStatusEvent), NotUsed],
    val remove: String => Unit,
    val close: () => Unit
)

/**
 * In-memory publish/subscribe channel for pipeline run-status events, optionally fanned out
 * across backend instances via a [[PipelineRunNotifyBus]] (HEL-1168 design.md D5-D7).
 *
 * Every live subscriber for a pipelineId receives every event published for that pipeline id
 * -- HEL-1168 replaced the earlier single-`ActorRef`-per-pipeline map (an unconditional
 * `put` overwrite that silently starved every subscriber but the most recently registered one)
 * with a set of subscribers per pipeline id ([[RunSubscriberMap]]).
 */
final class PipelineRunRegistry(eventBus: PipelineRunNotifyBus = null)(implicit system: ActorSystem[_]) {
  private implicit val mat: Materializer = Materializer(system.classicSystem)

  // pipelineId -> every subscriber of that pipeline, single-pipeline and shared. The only record of who is listening.
  private val refs = new RunSubscriberMap

  // HEL-2276: events a shared stream may hold for a slow reader before it is failed (never dropped silently).
  private val SharedBufferSize = 256
  // HEL-2276: a shared subscription nobody ever reads is cancelled after this; the route closes it sooner.
  private val UnreadTimeout = 60.seconds

  // HEL-1168 design.md D6: registering here (rather than the bus polling the registry) keeps
  // PipelineRunNotifyBus ignorant of PipelineRunRegistry's existence -- the bus only knows how
  // to send/receive raw (pipelineId, RunStatusEvent) pairs. The bus itself drops any notification
  // whose originInstanceId matches its own (D7 self-echo guard) before this handler ever runs, so
  // `broadcastLocal` below is never called twice for the instance that originated an event.
  if (eventBus != null) {
    eventBus.onReceive((pipelineId, event) => broadcastLocal(pipelineId, event))
  }

  /** HEL-2258 D10: called when a pipeline gains its first subscriber on this backend, whichever stream it is. */
  def onFirstSubscriber(listener: String => Unit): Unit = refs.onFirstSubscriber(listener)

  /** HEL-2258 D10: the pipelines with an open event stream on this backend. */
  def watchedPipelineIds(): Set[String] = refs.watchedPipelineIds()

  // `draining` (not `immediately`) so the final terminal RunStatusEvent
  // ("succeeded"/"failed"/"dry_run") that was just enqueued before the
  // Success completion signal still reaches the SSE subscriber. With
  // `immediately`, the stream can close before its buffered messages emit.
  private val completionMatcher: PartialFunction[Any, CompletionStrategy] = {
    case ActorStatus.Success(_) => CompletionStrategy.draining
  }
  private val failureMatcher: PartialFunction[Any, Throwable] = PartialFunction.empty

  /**
   * Create a new SSE source for pipelineId and return it.
   * The source emits RunStatusEvent values published via publish and
   * completes when a terminal event is published.
   */
  def subscribe(pipelineId: String): Source[RunStatusEvent, NotUsed] = {
    // HEL-1168 task 1.2: the subscriber leaves the map once its stream terminates (client disconnect, or normal
    // completion). `done` fires exactly once however the stream ended.
    val ((ref, done), source) = Source
      .actorRef[RunStatusEvent](completionMatcher, failureMatcher, 8, OverflowStrategy.dropHead)
      .watchTermination()(Keep.both)
      .preMaterialize()

    val subscriber = new RunSubscriber(ref, lasting = false)
    refs.add(pipelineId, subscriber)
    done.onComplete(_ => refs.remove(pipelineId, subscriber))(system.executionContext)
    source
  }

  /** HEL-2276 D2: one lasting subscriber on each of `pipelineIds`. It is told terminal statuses only and stays
   *  registered when a run ends. A reader that falls `SharedBufferSize` events behind has its stream failed. */
  def subscribeMany(pipelineIds: Seq[String]): SharedRunSubscription = {
    val ((ref, done), publisher) = Source
      .actorRef[(String, RunStatusEvent)](completionMatcher, failureMatcher, SharedBufferSize, OverflowStrategy.fail)
      .watchTermination()(Keep.both)
      .toMat(Sink.asPublisher[(String, RunStatusEvent)](fanout = false).addAttributes(
        ActorAttributes.streamSubscriptionTimeout(UnreadTimeout, StreamSubscriptionTimeoutTerminationMode.cancel)))(Keep.both)
      .run()

    val subscriber = new RunSubscriber(ref, lasting = true)
    val held       = ConcurrentHashMap.newKeySet[String]()
    pipelineIds.foreach { id => held.add(id); refs.add(id, subscriber) }

    def remove(pipelineId: String): Unit =
      if (held.remove(pipelineId)) refs.remove(pipelineId, subscriber)
    def removeAll(): Unit = held.forEach(id => remove(id))

    done.onComplete(_ => removeAll())(system.executionContext)
    new SharedRunSubscription(
      Source.fromPublisher(publisher),
      remove,
      // A stream that has already ended has no actor left to tell.
      () => { removeAll(); if (!done.isCompleted) subscriber.complete() }
    )
  }

  /**
   * Broadcast `event` to every current LOCAL subscriber for pipelineId (i.e. subscribers whose
   * SSE connection is held open on THIS instance). Never itself triggers a remote NOTIFY --
   * used both by `publish` (below, always) and by the eventBus receive-handler above (for events
   * that originated on a different instance).
   */
  private def broadcastLocal(pipelineId: String, event: RunStatusEvent): Unit =
    if (RunStatusEvent.isTerminal(event.status)) {
      val told = refs.takeForTerminal(pipelineId)
      told.foreach(_.tell(pipelineId, event))
      told.filterNot(_.lasting).foreach(_.complete())
    } else refs.singles(pipelineId).foreach(_.tell(pipelineId, event))

  /**
   * Publish event to every current subscriber for pipelineId, on every backend instance.
   * On terminal events the single-pipeline streams are completed and leave the local map; shared ones stay.
   *
   * Always broadcasts to this instance's own local subscribers first (synchronously), THEN --
   * only when an eventBus is wired (HEL-1168 design.md D6, nullable-optional collaborator; a
   * fixture/test that constructs this class with no eventBus gets pure local-only broadcast,
   * unchanged from pre-HEL-1168 behaviour) -- notifies every OTHER instance via Postgres
   * LISTEN/NOTIFY so their own local subscribers receive the same event.
   */
  def publish(pipelineId: String, event: RunStatusEvent): Unit = {
    broadcastLocal(pipelineId, event)
    if (eventBus != null) eventBus.notifyRemote(pipelineId, event)
  }

  /** Test-only accessor: the number of live local subscribers currently registered for
   *  pipelineId. Lets a disconnect-cleanup test (HEL-1168 task 1.2) wait deterministically for
   *  the async removal callback to have actually run, instead of racing it with a
   *  fixed sleep. */
  private[pipelines] def subscriberCountForTest(pipelineId: String): Int = refs.count(pipelineId)
}
