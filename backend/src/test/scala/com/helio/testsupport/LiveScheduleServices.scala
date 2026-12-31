package com.helio.testsupport

import com.helio.infrastructure.persistence.DbContext
import com.helio.infrastructure.persistence.pipelines.{PipelineRepository, PipelineScheduleRepository, PipelineStepRepository}
import com.helio.infrastructure.persistence.sources.DataSourceRepository
import com.helio.services.audit.AuditService
import com.helio.services.pipelines.{LiveScheduleAdmission, LiveScheduleConfig, LiveScheduleFacts, PipelineScheduleService}

import scala.concurrent.ExecutionContext

/** A `PipelineScheduleService` wired as production wires it, with the default live limits. */
object LiveScheduleServices {
  def apply(ctx: DbContext, schedules: PipelineScheduleRepository, pipelines: PipelineRepository, audit: AuditService = null)(implicit
      ec: ExecutionContext
  ): PipelineScheduleService = {
    val facts = new LiveScheduleFacts(pipelines, new PipelineStepRepository(ctx), new DataSourceRepository(ctx))
    new PipelineScheduleService(schedules, pipelines, new LiveScheduleAdmission(schedules, facts, LiveScheduleConfig.Defaults), audit)
  }
}
