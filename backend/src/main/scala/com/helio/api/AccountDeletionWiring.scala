package com.helio.api

import com.helio.api.http.CookieConfig
import com.helio.api.routes.account.AccountDeletionRoutes
import com.helio.domain.model.AuthenticatedUser
import com.helio.domain.util.{Clock, SystemClock}
import com.helio.infrastructure.persistence.DbContext
import com.helio.infrastructure.persistence.account.{AccountDeletionJobRepository, AccountDeletionRequestRepository, AccountOwnedRowsRepository, AccountSharedRowsRepository}
import com.helio.infrastructure.persistence.audit.AuditEventRepository
import com.helio.infrastructure.persistence.auth.UserRepository
import com.helio.infrastructure.persistence.pipelines.PipelineRepository
import com.helio.infrastructure.persistence.sources.{ConnectorRepository, DataSourceRepository, StoredObjectDeletionRepository}
import com.helio.infrastructure.storage.FileSystem
import com.helio.services.account.{AccountDeletionRequestService, AccountDeletionService, AccountDeletionSteps, ProviderRevocation, StuckDeletionNotice}
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.http.scaladsl.server.Route

import scala.concurrent.duration.DurationInt
import scala.concurrent.{ExecutionContext, Future}

/** HEL-562: account deletion, the request routes and the job (`Main` runs the job on the scheduler tick). */
private[api] final class AccountDeletionWiring(
    core: ApiRoutesCoreWiring,
    dbContext: DbContext,
    userRepo: UserRepository,
    pipelineRepo: PipelineRepository,
    dataSourceRepo: DataSourceRepository,
    connectorRepo: ConnectorRepository,
    fileSystem: FileSystem,
    cookieConfig: CookieConfig,
    providers: Seq[ProviderRevocation]
)(implicit system: ActorSystem[_]) {

  private implicit val ec: ExecutionContext = system.executionContext

  // Always a real audit repository: the two entries of a deletion are written inside its own transactions.
  private val audit    = new AuditEventRepository(dbContext)
  private val jobs     = new AccountDeletionJobRepository(dbContext, audit)
  private val requests = new AccountDeletionRequestService(
    userRepo, core.authService, core.mfaServiceOpt, core.loginThrottle, new AccountDeletionRequestRepository(dbContext, audit), SystemClock
  )

  private val httpRoutes = new AccountDeletionRoutes(requests, cookieConfig)

  def routes(user: AuthenticatedUser): Route = httpRoutes.routes(user)

  def job(
      clock: Clock = SystemClock,
      afterStep: String => Future[Unit] = _ => Future.unit,
      ownerEmails: Set[String] = core.userTierConfig.ownerEmails
  ): AccountDeletionService = {
    val steps = new AccountDeletionSteps(
      new AccountOwnedRowsRepository(dbContext), new AccountSharedRowsRepository(dbContext), jobs, pipelineRepo, dataSourceRepo,
      connectorRepo, new StoredObjectDeletionRepository(dbContext), fileSystem, providers, clock, system.classicSystem.scheduler,
      30.seconds
    )
    val notice = new StuckDeletionNotice(jobs, core.emailProvider.sender, ownerEmails, clock)
    new AccountDeletionService(jobs, steps, clock, notice, afterStep = afterStep)
  }
}
