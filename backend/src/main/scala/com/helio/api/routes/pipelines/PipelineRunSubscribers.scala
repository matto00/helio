package com.helio.api.routes.pipelines

import org.apache.pekko.actor.{ActorRef, Status => ActorStatus}

import java.util.concurrent.ConcurrentHashMap
import java.util.{Set => JSet}
import scala.jdk.CollectionConverters._

/** One subscriber of a pipeline's run events. A `lasting` one is a shared (multi-pipeline) stream: it stays registered when a
 *  run ends and is told only terminal statuses, each with its pipeline id. A single one is told everything and ends with the run. */
private[pipelines] final class RunSubscriber(val ref: ActorRef, val lasting: Boolean) {
  def tell(pipelineId: String, event: RunStatusEvent): Unit =
    if (lasting) ref ! ((pipelineId, event)) else ref ! event
  def complete(): Unit = ref ! ActorStatus.Success(())
}

/** HEL-2276 D2: the one record of who listens to which pipeline. Every add and remove goes through `compute` on the
 *  pipeline's entry, so a terminal delivery takes the single subscribers out in the same step in which it reads them, and no
 *  subscriber can arrive in a set that is then thrown away (HEL-2273 G4). An empty set leaves the map. */
private[pipelines] final class RunSubscriberMap {

  private val byPipeline = new ConcurrentHashMap[String, JSet[RunSubscriber]]()

  @volatile private var firstSubscriber: String => Unit = _ => ()

  def onFirstSubscriber(listener: String => Unit): Unit = firstSubscriber = listener

  def add(pipelineId: String, subscriber: RunSubscriber): Unit = {
    var first = false
    byPipeline.compute(pipelineId, (_, current) => {
      val set = if (current == null) ConcurrentHashMap.newKeySet[RunSubscriber]() else current
      first = set.isEmpty
      set.add(subscriber)
      set
    })
    // Outside `compute`: the listener must not run while the pipeline's entry is locked.
    if (first) firstSubscriber(pipelineId)
  }

  /** The pipelines somebody is listening to. An empty set leaves the map, so every key counts. */
  def watchedPipelineIds(): Set[String] = byPipeline.keySet.asScala.toSet

  def remove(pipelineId: String, subscriber: RunSubscriber): Unit = {
    byPipeline.computeIfPresent(pipelineId, (_, set) => {
      set.remove(subscriber)
      if (set.isEmpty) null else set
    })
    ()
  }

  /** Who hears a run that has ended: everyone registered now; the single ones are removed as they are read. */
  def takeForTerminal(pipelineId: String): Vector[RunSubscriber] = {
    var told = Vector.empty[RunSubscriber]
    byPipeline.computeIfPresent(pipelineId, (_, set) => {
      told = set.asScala.toVector
      told.filterNot(_.lasting).foreach(set.remove)
      if (set.isEmpty) null else set
    })
    told
  }

  /** Who hears progress: the single-pipeline subscribers only. */
  def singles(pipelineId: String): Vector[RunSubscriber] =
    Option(byPipeline.get(pipelineId)).fold(Vector.empty[RunSubscriber])(_.asScala.filterNot(_.lasting).toVector)

  def count(pipelineId: String): Int = Option(byPipeline.get(pipelineId)).fold(0)(_.size())
}
