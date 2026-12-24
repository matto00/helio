package com.helio.domain.connectors

import com.helio.domain.engine.{SchemaInferenceEngine, SourceReadLimits}
import com.helio.domain.model.{InferredSchema, UserId}
import com.helio.services.sources.formats.ParquetChildProcess
import com.helio.services.sources.formats.ObjectFormatLimits.Caps
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.pattern
import org.slf4j.LoggerFactory
import spray.json.JsValue

import scala.concurrent.duration._
import scala.concurrent.{ExecutionContext, Future}

/** What one object read needs that is the vendor's: where the object is, the format the user asked for (if any), the shape check of the config (run
 *  before anything else, so a bad config costs no request) and how to build the vendor client for this read, from the read's remaining time. */
final case class ObjectReadPlan(
    loc: ObjectLocation,
    format: Option[String],
    validation: Either[String, Unit],
    clientFor: (() => FiniteDuration) => ObjectStoreClient
)

private[connectors] object ObjectStorageDriverCore {

  /** HEL-568 D3a: a request is cut off at the same deadline the expiry timer ends the read at, so its failure can arrive first. A read that failed
   *  once the deadline has passed reports the timeout, never a racing "could not be reached". */
  def settle[A](result: Either[String, A], overdue: Boolean, timeoutMessage: String): Either[String, A] =
    if (overdue && result.isLeft) Left(timeoutMessage) else result
}

/** HEL-564 D6, extracted for HEL-568 D2: the vendor-neutral half of an object-storage driver, shared by the Cloud Storage and S3 drivers. Behaviour is
 *  exactly what `GcsConnectorDriver` did inline: every read first asks `ownerGate` whether the vendor's flag is on for the source's owner (fail closed:
 *  no answer is "not available"), and one total deadline covers the gate, the credential, stat, the permit wait, the read and the parse. The deadline
 *  wraps the permit from outside: when it passes, the caller stops waiting, and the permit is held until the read and parse return, so the shared
 *  large-read budget is never over-granted. A request still on the network is aborted at that deadline (`GuardedObjectFetch`), so its read returns
 *  then; only work that cannot be aborted (a parse) keeps the permit longer. Rows are charged to the rows pool.
 *
 *  This class names no credential source: the credential is whatever the plan's client was built with. */
private[connectors] final class ObjectStorageDriverCore(
    ownerGate: UserId => Future[Option[Boolean]],
    offMessage: String,
    unavailableMessage: String,
    failedMessage: String,
    readLabel: String,
    totalTimeout: FiniteDuration,
    rowsPool: WeightedReadPool,
    largeReadGate: LargeReadGate,
    caps: Caps,
    parquetChild: () => ParquetChildProcess.Settings,
    logName: Class[_]
)(implicit system: ActorSystem[_]) {

  private implicit val ec: ExecutionContext = system.executionContext
  private val log                           = LoggerFactory.getLogger(logName)
  private val InferRows                     = 100
  private val systemDefault: Long           = RestResponseReads.maxStrictBytes(system)

  val timeoutMessage: String = s"$readLabel read did not finish within ${totalTimeout.toSeconds} s"

  /** The full read on one shared deadline. `body` gets the client and the deadline check. A deadline that passes first is the timeout message. */
  def withClient[A](plan: ObjectReadPlan, principal: UserId)(
      body: (ObjectStoreClient, () => Boolean) => Future[Either[String, A]]
  ): Future[Either[String, A]] =
    plan.validation match {
      case Left(err) => Future.successful(Left(err))
      case Right(()) =>
        val deadline = totalTimeout.fromNow
        val client   = plan.clientFor(() => deadline.timeLeft)
        val run: Future[Either[String, A]] = Future.unit.flatMap(_ => ownerGate(principal)).flatMap {
          case Some(true)  => body(client, () => deadline.isOverdue())
          case Some(false) => Future.successful(Left(offMessage))
          case None        => Future.successful(Left(unavailableMessage))
        }.recover { case e =>
          log.warn(s"$readLabel read failed: ${e.getClass.getName}")
          Left(failedMessage)
        }.map(ObjectStorageDriverCore.settle(_, !deadline.hasTimeLeft(), timeoutMessage))
        val expiry = pattern.after(totalTimeout)(Future.successful(Left(timeoutMessage): Either[String, A]))(system)
        Future.firstCompletedOf(Seq(run, expiry))
    }

  /** Up to `want` rows, charged to `account` (the rows pool): the parse layer's rows are cut to `want` and their estimate is charged without waiting. */
  private def readRows(plan: ObjectReadPlan, principal: UserId, account: RowsAccount, want: Int): Future[Either[String, Vector[JsValue]]] =
    withClient(plan, principal) { (client, ended) =>
      ObjectStorageRead.read(client, plan.loc, plan.format, caps, largeReadGate, systemDefault, ended, timeoutMessage, parquetChild()).map(_.flatMap { rows =>
        val kept = rows.take(want)
        if (account != null && !account.charge(RestRowEstimate.bytes(kept))) Left(SourceReadLimits.SourceRowsBusyMessage) else Right(rows.take(want))
      })
    }

  /** The connection test: open and stat only (proves the credential, the permission and the object). */
  def test(plan: ObjectReadPlan, principal: UserId): Future[Either[String, Unit]] =
    withClient(plan, principal)((client, _) => ObjectStorageRead.check(client, plan.loc))

  /** The schema inferred from the object's first 100 rows. */
  def inferSchema(plan: ObjectReadPlan, principal: UserId): Future[Either[String, InferredSchema]] =
    RowsUnit.run(null, SourceReadLimits.objectClaimBytes(InferRows), rowsPool) { account =>
      readRows(plan, principal, account, InferRows).map(_.flatMap(SchemaInferenceEngine.inferSchemaFromRows))
    }

  /** The run path's read: the rows-pool claim first, then the read. `rows` is the run's unit, or `null` for a standalone unit on the shared pool.
   *  Reads `maxRows + 1` rows so truncation is proven, never guessed. */
  def fetchInUnit(plan: ObjectReadPlan, maxRows: Int, principal: UserId, rows: RowsHold): Future[Either[String, FetchOutcome]] =
    RowsUnit.run(rows, SourceReadLimits.objectClaimBytes(maxRows + 1), rowsPool) { account =>
      readRows(plan, principal, account, maxRows + 1).map(_.map { r =>
        FetchOutcome(r.take(maxRows), truncated = r.size > maxRows, availableRowCount = None)
      })
    }
}
