package com.helio.services.account

import com.helio.domain.connectors.SqlPoolRegistry
import com.helio.domain.model._
import com.helio.domain.util.Clock
import com.helio.infrastructure.persistence.account.{AccountDeletionJobRepository, AccountOwnedRowsRepository, AccountSharedRowsRepository, OtherUsersPanels}
import com.helio.infrastructure.persistence.pipelines.PipelineRepository
import com.helio.infrastructure.persistence.sources.{ConnectorRepository, DataSourceRepository, StoredObjectDeletionRepository}
import com.helio.infrastructure.storage.FileSystem
import org.apache.pekko.actor.Scheduler
import org.apache.pekko.pattern.after
import org.slf4j.LoggerFactory

import java.time.Instant
import scala.concurrent.duration.FiniteDuration
import scala.concurrent.{ExecutionContext, Future}
import scala.util.control.NonFatal

/** Ends Helio's access at one provider for a user: Helio's copy first, then one revoke call. */
final case class ProviderRevocation(provider: String, revoke: UserId => Future[Unit])

/** HEL-562 D7: the ordered steps of an account deletion. Every step deletes "what is still there" in short transactions, so
 *  a stop anywhere, or two workers by accident, is harmless. `keepLease` is called before every item; it fails once the
 *  lease is lost. Pipelines go before sources (the V99 trigger), and the user row last. */
class AccountDeletionSteps(
    owned: AccountOwnedRowsRepository,
    shared: AccountSharedRowsRepository,
    jobs: AccountDeletionJobRepository,
    pipelineRepo: PipelineRepository,
    dataSourceRepo: DataSourceRepository,
    connectorRepo: ConnectorRepository,
    queue: StoredObjectDeletionRepository,
    fileSystem: FileSystem,
    providers: Seq[ProviderRevocation],
    clock: Clock,
    scheduler: Scheduler,
    providerTimeout: FiniteDuration
)(implicit ec: ExecutionContext) {

  import AccountDeletionSteps._

  private val log = LoggerFactory.getLogger(getClass)

  def all(userId: UserId, keepLease: () => Future[Unit]): Vector[(String, () => Future[Unit])] = {
    val user = AuthenticatedUser(userId)
    def each[A](items: Future[Seq[A]])(work: A => Future[Unit]): Future[Unit] =
      items.flatMap(_.foldLeft(Future.unit)((done, item) => done.flatMap(_ => keepLease()).flatMap(_ => work(item))))

    Vector(
      "providers"    -> (() => each(Future.successful(providers))(revoke(_, userId))),
      "hand-over"    -> (() => shared.handOver(userId)),
      "old-settings" -> (() => shared.deleteOldSettings(userId)),
      "schedules"    -> (() => owned.deleteSchedules(userId)),
      "dashboards"   -> (() => each(owned.dashboardIds(userId))(id => owned.deleteDashboard(userId, DashboardId(id)))),
      "pipelines"    -> (() => each(owned.pipelineIds(userId)) { id =>
        val before = OtherUsersPanels.beforePipelineDelete(userId, id).andThen(owned.deletePipelineGrants(id))
        pipelineRepo.deleteAfter(PipelineId(id), user)(before).map(_ => ())
      }),
      "sources"      -> (() => each(shared.foreignRoots(userId)) { case (source, owner) => shared.replaceSource(userId, source, owner) }
        .flatMap(_ => each(owned.sourceIds(userId))(deleteSource(userId, _)))),
      "connectors"   -> (() => each(owned.connectorIds(userId))(id => connectorRepo.delete(ConnectorId(id), user).map(_ => ()))
        .flatMap(_ => owned.deleteCredentials(userId))),
      "rest"         -> (() => owned.deleteAlerts(userId)
        .flatMap(_ => each(owned.imageUploads(userId)) { case (id, key) =>
          secondPass(Seq(key)).flatMap(_ => owned.deleteImageUpload(userId, id))
        })
        .flatMap(_ => each(owned.conversations(userId)) { case (id, key) =>
          secondPass(Seq(key)).flatMap(_ => owned.deleteConversation(userId, id))
        })
        .flatMap(_ => owned.deleteRecords(userId))
        .flatMap(_ => queueOrphanTranscripts(userId, None, keepLease))),
      "user"         -> (() => jobs.removeUser(userId))
    )
  }

  /** One bounded call. An outage or an error is logged by class only (never the token) and never blocks the deletion. */
  private def revoke(provider: ProviderRevocation, userId: UserId): Future[Unit] = {
    val timeout = after(providerTimeout, scheduler)(Future.failed(new ProviderTimedOut))
    Future.firstCompletedOf(Seq(Future.delegate(provider.revoke(userId)), timeout)).recover { case NonFatal(e) =>
      log.warn("Account deletion: ending access at {} failed ({})", provider.provider, e.getClass.getName)
    }
  }

  /** D13: the row trigger queues each file at the delete; this queues it once more, a day later, for a file written again by
   *  a run that was already going. Queued BEFORE the row goes, so a stop in between loses nothing. */
  private def secondPass(keys: Seq[String]): Future[Unit] = queue.enqueueOwnerGone(keys, later())

  private def later(): Instant = clock.now().plusSeconds(SecondPassSeconds)

  private def deleteSource(userId: UserId, sourceId: String): Future[Unit] =
    owned.sourceFileKeys(userId, sourceId)
      .flatMap(secondPass)
      .flatMap(_ => dataSourceRepo.deleteUnrooted(DataSourceId(sourceId), AuthenticatedUser(userId)))
      .map(deleted => if (deleted) SqlPoolRegistry.default.evict(DataSourceId(sourceId)))

  /** Transcript files under the user's folder that no row names any more. */
  private def queueOrphanTranscripts(userId: UserId, cursor: Option[String], keepLease: () => Future[Unit]): Future[Unit] =
    keepLease()
      .flatMap(_ => fileSystem.list(s"assistant-conversations/${userId.value}/", cursor))
      .flatMap { page =>
        queue.enqueueOrphan(page.names, clock.now(), later()).flatMap { _ =>
          page.nextCursor.fold(Future.unit)(next => queueOrphanTranscripts(userId, Some(next), keepLease))
        }
      }
}

object AccountDeletionSteps {
  val SecondPassSeconds: Long = 24L * 60 * 60

  final class ProviderTimedOut extends RuntimeException("the provider did not answer in time")
}
