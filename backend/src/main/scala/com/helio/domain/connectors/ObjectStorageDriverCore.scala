package com.helio.domain.connectors

import com.helio.domain.engine.{FileSourceMessages, SchemaInferenceEngine, SourceReadLimits}
import com.helio.domain.model.{InferredSchema, UserId}
import com.helio.services.sources.formats.ParquetChildProcess
import com.helio.services.sources.formats.ObjectFormatLimits.Caps
import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.pattern
import org.slf4j.LoggerFactory
import spray.json.{JsObject, JsValue}

import scala.concurrent.duration._
import scala.concurrent.{ExecutionContext, Future}

/** What one object read needs that is the vendor's: where the object is, the format the user asked for (if any), the shape check of the config (run
 *  before anything else, so a bad config costs no request) and how to build the vendor client for this read, from the read's remaining time.
 *
 *  HEL-583: with `objectMatch` the source is every object `loc.key` (a prefix or pattern) matches; `rowCap` is its configured cap, `listRefused` the
 *  vendor's text for a refused listing, and `keyReadable` the vendor's shape check of one listed key. HEL-587: `refreshMode` says whether all the
 *  matching objects are read or only the newest. */
final case class ObjectReadPlan(
    loc: ObjectLocation,
    format: Option[String],
    validation: Either[String, Unit],
    clientFor: (() => FiniteDuration) => ObjectStoreClient,
    objectMatch: Option[ObjectMatch] = None,
    rowCap: Option[Int] = None,
    listRefused: String = "",
    keyReadable: String => Boolean = _ => true,
    refreshMode: ObjectRefreshMode = ObjectRefreshMode.Same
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
 *  HEL-583: a prefix or glob source goes through [[ObjectUnionRead]] on the same gate, deadline, permit and pool, and infers its schema over the same
 *  rows a run reads.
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
  private val systemDefault: Long           = RestResponseReads.maxStrictBytes(system)

  val timeoutMessage: String = s"$readLabel read did not finish within ${totalTimeout.toSeconds} s"

  private def timeoutFor(plan: ObjectReadPlan): String =
    if (plan.objectMatch.isEmpty) timeoutMessage
    else if (plan.refreshMode == ObjectRefreshMode.Newest) timeoutMessage + MultiObjectMessages.NewestTimeoutAdvice
    else timeoutMessage + MultiObjectMessages.TimeoutAdvice

  /** The full read on one shared deadline. `body` gets the client and the deadline check. A deadline that passes first is the timeout message. */
  def withClient[A](plan: ObjectReadPlan, principal: UserId)(
      body: (ObjectStoreClient, () => Boolean) => Future[Either[String, A]]
  ): Future[Either[String, A]] =
    plan.validation match {
      case Left(err) => Future.successful(Left(err))
      case Right(()) =>
        val deadline = totalTimeout.fromNow
        val client   = plan.clientFor(() => deadline.timeLeft)
        val timedOut = timeoutFor(plan)
        val run: Future[Either[String, A]] = Future.unit.flatMap(_ => ownerGate(principal)).flatMap {
          case Some(true)  => body(client, () => deadline.isOverdue())
          case Some(false) => Future.successful(Left(offMessage))
          case None        => Future.successful(Left(unavailableMessage))
        }.recover { case e =>
          log.warn(s"$readLabel read failed: ${e.getClass.getName}")
          Left(failedMessage)
        }.map(ObjectStorageDriverCore.settle(_, !deadline.hasTimeLeft(), timedOut))
        val expiry = pattern.after(totalTimeout)(Future.successful(Left(timedOut): Either[String, A]))(system)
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

  private def limits(plan: ObjectReadPlan, rowCap: Int, ended: () => Boolean): UnionLimits =
    UnionLimits(caps, rowCap, SourceReadLimits.ObjectReadBudgetBytes, largeReadGate, systemDefault, ended, timeoutFor(plan), parquetChild())

  /** The union of a prefix or glob source's objects, up to `rowCap` rows. */
  private def readUnion(
      plan: ObjectReadPlan,
      mode: ObjectMatch,
      principal: UserId,
      account: RowsAccount,
      rowCap: Int
  ): Future[Either[String, UnionRows]] =
    withClient(plan, principal) { (client, ended) =>
      ObjectUnionRead.read(client, plan.loc.bucket, ObjectMatcher(mode, plan.loc.key), plan.refreshMode, plan.format, plan.keyReadable,
        plan.listRefused, limits(plan, rowCap, ended), account)
    }

  /** The connection test: open and stat only (proves the credential, the permission and the object). A prefix or glob source lists up to its first
   *  match and stats that (proves list and read permission). */
  def test(plan: ObjectReadPlan, principal: UserId): Future[Either[String, Unit]] =
    withClient(plan, principal) { (client, ended) =>
      plan.objectMatch match {
        case None => ObjectStorageRead.check(client, plan.loc)
        case Some(mode) =>
          ObjectUnionRead.check(client, plan.loc.bucket, ObjectMatcher(mode, plan.loc.key), plan.refreshMode, plan.format, plan.keyReadable,
            plan.listRefused, limits(plan, SourceReadLimits.DefaultRowCap, ended))
      }
    }

  /** One object's rows up to the source's row cap, held in the rows pool while `use` runs over them. It gets the rows, the cap and whether the file
   *  holds more (one row past the cap is read, so that is known). */
  private def withFileRows[A](plan: ObjectReadPlan, principal: UserId)(
      use: (Vector[JsValue], Int, Boolean) => Either[String, A]
  ): Future[Either[String, A]] =
    SourceReadLimits.storedRowCap(plan.rowCap) match {
      case Left(err) => Future.successful(Left(err))
      case Right(cap) =>
        RowsUnit.run(null, SourceReadLimits.objectClaimBytes(cap + 1), rowsPool) { account =>
          readRows(plan, principal, account, cap + 1).map(_.flatMap(rows => use(rows.take(cap), cap, rows.size > cap)))
        }
    }

  /** The schema inferred from the rows a run reads (the source's row cap), for one object as for a prefix or glob, saying what such a read
   *  leaves out. */
  def inferSchema(plan: ObjectReadPlan, principal: UserId): Future[Either[String, InferredSchema]] = {
    val inferred = plan.objectMatch match {
      case None =>
        withFileRows(plan, principal) { (rows, cap, cut) =>
          SchemaInferenceEngine.inferSchemaFromRows(rows).map(_.copy(readNotice = Option.when(cut)(MultiObjectMessages.fileRowsNotice(cap))))
        }
      case Some(mode) =>
        SourceReadLimits.storedRowCap(plan.rowCap) match {
          case Left(err) => Future.successful(Left(err))
          case Right(cap) =>
            RowsUnit.run(null, SourceReadLimits.objectClaimBytes(cap + 1), rowsPool) { account =>
              readUnion(plan, mode, principal, account, cap).map(_.flatMap { union =>
                SchemaInferenceEngine.inferSchemaFromRows(union.rows).map(
                  _.copy(readNotice = MultiObjectMessages.readNotice(union.rowCapCut, union.leftOut, cap, union.objectsRead, union.newest.isDefined))
                )
              })
            }
        }
    }
    inferred.map(_.left.map(FileSourceMessages.of))
  }

  private val PreviewRows = 10

  /** The rows a preview shows: the first 10 of the rows a run reads (the source's row cap), so the preview's columns are the run's. One object's rows
   *  are flattened by [[ObjectPreviewRows]] over all of them; a prefix or glob source's union is flattened already. */
  def preview(plan: ObjectReadPlan, principal: UserId): Future[Either[String, FetchOutcome]] =
    if (plan.objectMatch.isEmpty)
      withFileRows(plan, principal) { (window, _, _) =>
        ObjectPreviewRows(window.collect { case o: JsObject => o }, PreviewRows).left.map(FileSourceMessages.of)
          .map(FetchOutcome(_, truncated = window.size > PreviewRows, availableRowCount = None))
      }
    else
      SourceReadLimits.storedRowCap(plan.rowCap) match {
        case Left(err)  => Future.successful(Left(err))
        case Right(cap) => fetchInUnit(plan, cap, principal, null).map(_.map(o => o.copy(rows = o.rows.take(PreviewRows))))
      }

  /** The run path's read: the rows-pool claim first, then the read. `rows` is the run's unit, or `null` for a standalone unit on the shared pool.
   *  Reads `maxRows + 1` rows so truncation is proven, never guessed. */
  def fetchInUnit(plan: ObjectReadPlan, maxRows: Int, principal: UserId, rows: RowsHold): Future[Either[String, FetchOutcome]] =
    RowsUnit.run(rows, SourceReadLimits.objectClaimBytes(maxRows + 1), rowsPool) { account =>
      plan.objectMatch match {
        case None =>
          readRows(plan, principal, account, maxRows + 1).map(_.map { r =>
            FetchOutcome(r.take(maxRows), truncated = r.size > maxRows, availableRowCount = None)
          })
        case Some(mode) =>
          readUnion(plan, mode, principal, account, maxRows).map(_.map { union =>
            FetchOutcome(union.rows, truncated = union.rowCapCut || union.leftOut, availableRowCount = None,
              objectsRead = if (!union.rowCapCut && union.leftOut) Some(union.objectsRead) else None, newestObject = union.newest)
          })
      }
    }
}
