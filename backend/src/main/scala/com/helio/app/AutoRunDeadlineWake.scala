package com.helio.app

import com.helio.domain.model.PipelineId
import org.apache.pekko.actor.typed.ActorRef

import java.time.Instant
import java.util.concurrent.atomic.AtomicReference

/** HEL-1167 (design.md D2): the late-bound target of the armed-row listener. The debounce repository is built in `Main`
 *  before the scheduler service and the wake actor exist, so it is handed [[notifyArmed]] and the actor ref is set once
 *  afterwards. Before it is set a notification is dropped (the scheduler tick is the backstop). Never blocks. */
final class AutoRunDeadlineWake {
  private val target = new AtomicReference[Option[ActorRef[AutoRunWakeActor.Command]]](None)

  def set(ref: ActorRef[AutoRunWakeActor.Command]): Unit = target.set(Some(ref))

  def notifyArmed(pipelineId: PipelineId, fireAt: Instant): Unit =
    target.get().foreach(_ ! AutoRunWakeActor.WakeAt(pipelineId, fireAt))
}
