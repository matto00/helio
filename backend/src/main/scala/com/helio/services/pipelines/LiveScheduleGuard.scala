package com.helio.services.pipelines

import com.helio.domain.engine.LiveScheduleRules
import com.helio.domain.model.{AuthenticatedUser, DataSourceId, Pipeline}
import com.helio.infrastructure.persistence.pipelines.{PipelineRepository, PipelineStepRepository}
import com.helio.infrastructure.persistence.sources.DataSourceRepository
import com.helio.services.ServiceError

import scala.concurrent.{ExecutionContext, Future}

/** What one write would ADD to a pipeline's definition, judged by the live rules. Only additions are listed, so edits to a
 *  pipeline that already holds something excluded still work.
 *
 *  @param stepOps ops of steps this write adds or switches on
 *  @param stepSourceIds second-input sources this write newly makes an enabled step read
 *  @param rootSourceIds sources this write attaches as roots
 *  @param rootKinds kinds of roots whose source does not exist yet (an inline source)
 *  @param addedSteps the change in the number of enabled steps */
final case class LiveAddition(
    stepOps: Seq[String] = Nil,
    stepSourceIds: Seq[String] = Nil,
    rootSourceIds: Seq[String] = Nil,
    rootKinds: Seq[String] = Nil,
    addedSteps: Int = 0
) {
  def isEmpty: Boolean = stepOps.isEmpty && stepSourceIds.isEmpty && rootSourceIds.isEmpty && rootKinds.isEmpty && addedSteps <= 0
}

/** HEL-2258 D9: while a pipeline has an enabled live schedule, refuses a definition change that adds something a live
 *  pipeline may not contain. Call it after the caller's access and source-ownership checks and before the first write. */
final class LiveScheduleGuard(
    pipelineRepo: PipelineRepository,
    pipelineStepRepo: PipelineStepRepository,
    dataSourceRepo: DataSourceRepository
)(implicit ec: ExecutionContext) {

  private val facts = new LiveScheduleFacts(pipelineRepo, pipelineStepRepo, dataSourceRepo)

  def check(pipeline: Pipeline, user: AuthenticatedUser, addition: LiveAddition): Future[Either[ServiceError, Unit]] =
    if (addition.isEmpty) Future.successful(Right(()))
    else
      pipelineRepo.hasEnabledLiveScheduleInternal(pipeline.id).flatMap {
        case false => Future.successful(Right(()))
        case true =>
          reasons(pipeline, addition).map {
            case Vector() => Right(())
            case found    => Left(ServiceError.LiveScheduleRefused(message(pipeline, user, found)))
          }
      }

  private def reasons(pipeline: Pipeline, addition: LiveAddition): Future[Vector[String]] =
    for {
      stepKinds <- facts.kindsOf(ids(addition.stepSourceIds))
      rootKinds <- facts.kindsOf(ids(addition.rootSourceIds))
      tooMany   <- stepCountReason(pipeline, addition.addedSteps)
    } yield {
      // Each op and kind once, so the count rule of `check` is not applied to the added steps alone.
      val added = LiveScheduleRules.Input(addition.stepOps.distinct, rootKinds ++ addition.rootKinds, stepKinds, None)
      LiveScheduleRules.check(added).map(_.detail) ++ tooMany
    }

  private def ids(sourceIds: Seq[String]): Seq[DataSourceId] = sourceIds.filter(_.nonEmpty).map(DataSourceId(_))

  private def stepCountReason(pipeline: Pipeline, added: Int): Future[Option[String]] =
    if (added <= 0) Future.successful(None)
    else
      pipelineStepRepo.listByPipelineInternal(pipeline.id).map { steps =>
        val after = steps.count(_.enabled) + added
        Option.when(after > LiveScheduleRules.MaxSteps)(
          s"The pipeline would have $after enabled steps; a live schedule allows ${LiveScheduleRules.MaxSteps}."
        )
      }

  private def message(pipeline: Pipeline, user: AuthenticatedUser, found: Vector[String]): String = {
    val how =
      if (pipeline.ownerId.value == user.id.value) "Slow the schedule to 1 minute or slower first."
      else "Ask the pipeline's owner to slow the schedule to 1 minute or slower first."
    s"This pipeline has a live schedule. ${found.mkString(" ")} $how"
  }
}
