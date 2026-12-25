package com.helio.services.pipelines

import com.helio.domain.engine.PipelineCostEstimator
import com.helio.domain.model.{DataSourceId, PipelineId, UserId}
import com.helio.infrastructure.persistence.pipelines.{PipelineAutoRunDebounceRepository, PipelineRepository, PipelineRootRepository}
import com.helio.infrastructure.persistence.sources.DataSourceRepository
import org.slf4j.LoggerFactory

import java.time.Instant
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import scala.concurrent.{ExecutionContext, Future}
import scala.util.control.NonFatal

/** HEL-604 (design D7a): schedules the auto-runs of a stored webhook delivery, and on a scheduler tick those of a delivery
 *  whose scheduling never completed. The verdict is the dataset writes' (`evaluate`: empty means allowed). A denial is
 *  only logged: the sender is not a Helio user. */
final class WebhookDeliveryArming(
    pipelineRootRepo: PipelineRootRepository,
    pipelineRepo: PipelineRepository,
    dataSourceRepo: DataSourceRepository,
    debounceRepo: PipelineAutoRunDebounceRepository,
    evaluate: PipelineId => Future[Vector[PipelineCostEstimator.CostReason]]
)(implicit ec: ExecutionContext) {

  import WebhookDeliveryArming._

  private val log     = LoggerFactory.getLogger(classOf[WebhookDeliveryArming])
  private val healing = new AtomicBoolean(false)

  /** After a delivery committed: arms every pipeline reading the source, then marks THAT delivery armed. Never fails. */
  def delivered(sourceId: DataSourceId, sourceOwner: UserId, payloadId: UUID, clock: () => Instant): Future[Unit] =
    armPipelines(sourceId, sourceOwner, clock)
      .flatMap(complete => if (complete) dataSourceRepo.markWebhookRunArmed(payloadId) else Future.unit)
      .recover { case NonFatal(e) => log.error(s"Auto-run arming of a delivery to source ${sourceId.value} failed", e) }

  /** The tick's pass over deliveries still unarmed after [[HealAfterSeconds]] and younger than [[GiveUpAfterSeconds]], one
   *  after another. At most one pass per instance at a time; never fails. */
  def healLost(clock: () => Instant): Future[Unit] =
    if (!healing.compareAndSet(false, true)) Future.unit
    else {
      val now = clock()
      dataSourceRepo
        .unarmedWebhookDeliveries(now.minusSeconds(GiveUpAfterSeconds), now.minusSeconds(HealAfterSeconds))
        .flatMap(_.foldLeft(Future.unit)((done, lost) =>
          done.flatMap(_ => delivered(lost.sourceId, lost.ownerId, lost.payloadId, clock))))
        .recover { case NonFatal(e) => log.error("Re-arming lost webhook deliveries failed", e) }
        .andThen { case _ => healing.set(false) }
    }

  /** One pipeline after another, so a delivery never holds more than one privileged connection. `false`: at least one
   *  pipeline could not be evaluated or armed. */
  private def armPipelines(sourceId: DataSourceId, sourceOwner: UserId, clock: () => Instant): Future[Boolean] =
    pipelineRootRepo.listPipelineIdsForDataSourceInternal(sourceId).flatMap { pipelineIds =>
      pipelineIds.foldLeft(Future.successful(true)) { (sofar, pipelineId) =>
        sofar.flatMap(ok => armPipeline(pipelineId, sourceId, sourceOwner, clock).map(_ && ok))
      }
    }

  private def armPipeline(pipelineId: PipelineId, sourceId: DataSourceId, sourceOwner: UserId, clock: () => Instant): Future[Boolean] =
    Future.delegate(pipelineRepo.findByIdInternal(pipelineId).flatMap {
      case None => Future.unit // deleted since it was listed
      case Some(pipeline) =>
        evaluate(pipelineId).flatMap { reasons =>
          if (reasons.isEmpty) debounceRepo.armForDelivery(pipelineId, pipeline.ownerId, sourceOwner, clock)
          else {
            log.info(
              "Webhook delivery to source {}: pipeline {} denied auto-run: {}",
              sourceId.value, pipelineId.value, reasons.map(r => s"${r.code}: ${r.detail}").mkString("; ")
            )
            Future.unit
          }
        }
    }).map(_ => true).recover { case NonFatal(e) =>
      log.error(s"Auto-run arming of pipeline ${pipelineId.value} for data source ${sourceId.value} failed", e)
      false
    }
}

object WebhookDeliveryArming {
  val HealAfterSeconds: Long   = 30L
  val GiveUpAfterSeconds: Long = 600L
}
